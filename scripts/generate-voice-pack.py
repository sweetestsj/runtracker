#!/usr/bin/env python3
"""
Self-hosted offline Voice Pack generator for RunTracker (Apple Silicon Mac mini).

Produces a flat ZIP archive (<packId>.zip) containing manifest.json (schemaVersion 1)
and all canonical WAV clips, plus <packId>.meta.json for the Companion Web portal and
/runtracker/admin personnel management page.

By default, the raw --sample audio file is NEVER copied into --out-dir. Pass
--store-sample explicitly if you want a tracked copy stored alongside the pack so
deleting the voice/person in /runtracker/admin removes it too.

Supported engines:
  - f5-tts     : F5-TTS local voice cloning (MPS on Apple Silicon, CPU fallback)
  - chatterbox : Chatterbox TTS local voice cloning (MPS on Apple Silicon, CPU fallback)
  - dry-run    : Python stdlib silent WAV generator (zero ML deps; used in CI & smoke tests)
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import shutil
import struct
import sys
import tempfile
import wave
import zipfile
from pathlib import Path
from typing import Dict, List, Optional, Tuple


SCHEMA_VERSION = 1
SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}$")


def build_canonical_phrases() -> List[Tuple[str, str]]:
    phrases: List[Tuple[str, str]] = [(f"num_{i}", str(i)) for i in range(60)]
    phrases.extend([
        ("point", "point"),
        ("kilometer_in", "kilometer in"),
        ("kilometers_in", "kilometers in"),
        ("mile_in", "mile in"),
        ("miles_in", "miles in"),
        ("split_pace", "split pace"),
        ("average_pace", "average pace"),
        ("current_pace", "current pace"),
        ("minute", "minute"),
        ("minutes", "minutes"),
        ("second", "second"),
        ("seconds", "seconds"),
        ("per_kilometer", "per kilometer"),
        ("per_mile", "per mile"),
        ("run_started", "Run started"),
        ("run_paused", "Run paused"),
        ("run_resumed", "Run resumed"),
        ("auto_paused", "Auto paused"),
        ("resumed", "Resumed"),
        ("run_completed", "Run completed"),
    ])
    return phrases


def slugify(raw: str, fallback: str) -> str:
    lowered = raw.strip().lower()
    cleaned = re.sub(r"[^a-z0-9_-]+", "-", lowered)
    cleaned = re.sub(r"-{2,}", "-", cleaned).strip("-_")
    cleaned = cleaned[:64]
    if not cleaned or not SLUG_RE.match(cleaned):
        return fallback
    return cleaned


def write_silent_wav(path: Path, duration_ms: int = 180, sample_rate: int = 22050) -> None:
    num_frames = max(1, int(sample_rate * (duration_ms / 1000.0)))
    silence = struct.pack("<" + "h" * num_frames, *([0] * num_frames))
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(silence)


def detect_torch_device() -> str:
    import torch  # type: ignore

    if getattr(torch.backends, "mps", None) and torch.backends.mps.is_available():
        return "mps"
    if torch.cuda.is_available():
        return "cuda"
    return "cpu"


def synthesize_with_f5_tts(
    phrases: List[Tuple[str, str]],
    out_dir: Path,
    sample_path: Path,
    ref_text: str,
) -> None:
    try:
        from f5_tts.api import F5TTS  # type: ignore
    except ImportError as exc:
        raise RuntimeError(
            "F5-TTS is not installed. Install with: pip install f5-tts"
        ) from exc

    device = detect_torch_device()
    print(f"[f5-tts] Using device={device}", file=sys.stderr)
    tts = F5TTS(device=device)
    for key, text in phrases:
        target = out_dir / f"{key}.wav"
        tts.infer(
            ref_file=str(sample_path),
            ref_text=ref_text,
            gen_text=text,
            file_wave=str(target),
        )


def synthesize_with_chatterbox(
    phrases: List[Tuple[str, str]],
    out_dir: Path,
    sample_path: Path,
) -> None:
    try:
        import torchaudio  # type: ignore
        from chatterbox.tts import ChatterboxTTS  # type: ignore
    except ImportError as exc:
        raise RuntimeError(
            "Chatterbox TTS is not installed. Install with: pip install chatterbox-tts torchaudio"
        ) from exc

    device = detect_torch_device()
    print(f"[chatterbox] Using device={device}", file=sys.stderr)
    model = ChatterboxTTS.from_pretrained(device=device)
    for key, text in phrases:
        target = out_dir / f"{key}.wav"
        wav = model.generate(text, audio_prompt_path=str(sample_path))
        torchaudio.save(str(target), wav, model.sr)


def atomic_write_bytes(target: Path, data: bytes) -> None:
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent))
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.chmod(tmp_name, 0o644)
        os.replace(tmp_name, target)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def atomic_copy_file(src: Path, target: Path) -> None:
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent))
    os.close(fd)
    try:
        shutil.copyfile(src, tmp_name)
        os.chmod(tmp_name, 0o644)
        os.replace(tmp_name, target)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


def generate_pack(args: argparse.Namespace) -> Dict[str, object]:
    person_name = args.person.strip()
    display_name = args.name.strip()
    if not person_name:
        raise ValueError("--person must be non-empty")
    if not display_name:
        raise ValueError("--name must be non-empty")

    person_id = slugify(args.person_id or person_name, "person")
    pack_id = slugify(args.pack_id or f"{person_id}-{display_name}", "voice-pack")

    if not SLUG_RE.match(person_id) or not SLUG_RE.match(pack_id):
        raise ValueError("Invalid slug for person_id or pack_id")

    sample_path: Optional[Path] = None
    if args.engine != "dry-run":
        if not args.sample:
            raise ValueError(f"--sample is required for engine '{args.engine}'")
        sample_path = Path(args.sample).expanduser().resolve()
        if not sample_path.is_file():
            raise FileNotFoundError(f"Sample audio file not found: {sample_path}")
        if args.engine == "f5-tts" and not (args.ref_text or "").strip():
            raise ValueError("--ref-text is required for engine 'f5-tts'")
    elif args.sample:
        candidate = Path(args.sample).expanduser().resolve()
        if candidate.is_file():
            sample_path = candidate

    out_dir = Path(args.out_dir).expanduser().resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    phrases = build_canonical_phrases()
    created_at_iso = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    with tempfile.TemporaryDirectory(prefix=f"rt_voice_{pack_id}_") as tmp_dir_str:
        tmp_dir = Path(tmp_dir_str)
        clips_map: Dict[str, str] = {}

        if args.engine == "dry-run":
            for key, _phrase in phrases:
                filename = f"{key}.wav"
                write_silent_wav(tmp_dir / filename)
                clips_map[key] = filename
        elif args.engine == "f5-tts":
            assert sample_path is not None
            synthesize_with_f5_tts(phrases, tmp_dir, sample_path, args.ref_text.strip())
            for key, _phrase in phrases:
                clips_map[key] = f"{key}.wav"
        elif args.engine == "chatterbox":
            assert sample_path is not None
            synthesize_with_chatterbox(phrases, tmp_dir, sample_path)
            for key, _phrase in phrases:
                clips_map[key] = f"{key}.wav"
        else:
            raise ValueError(f"Unsupported engine: {args.engine}")

        manifest = {
            "schemaVersion": SCHEMA_VERSION,
            "packId": pack_id,
            "displayName": display_name,
            "personId": person_id,
            "personName": person_name,
            "createdAtIso": created_at_iso,
            "clips": clips_map,
        }
        manifest_bytes = json.dumps(manifest, indent=2, sort_keys=True).encode("utf-8")
        (tmp_dir / "manifest.json").write_bytes(manifest_bytes)

        zip_path = out_dir / f"{pack_id}.zip"
        tmp_zip_fd, tmp_zip_name = tempfile.mkstemp(prefix=f".{pack_id}.", suffix=".zip.tmp", dir=str(out_dir))
        os.close(tmp_zip_fd)
        try:
            with zipfile.ZipFile(tmp_zip_name, "w", compression=zipfile.ZIP_DEFLATED) as zf:
                zf.writestr("manifest.json", manifest_bytes)
                for key, filename in sorted(clips_map.items()):
                    clip_file = tmp_dir / filename
                    if not clip_file.is_file() or clip_file.stat().st_size <= 0:
                        raise RuntimeError(f"Generated clip missing or empty for key '{key}'")
                    zf.write(clip_file, arcname=filename)
            os.chmod(tmp_zip_name, 0o644)
            os.replace(tmp_zip_name, zip_path)
        except BaseException:
            try:
                os.unlink(tmp_zip_name)
            except OSError:
                pass
            raise

    sample_filename: Optional[str] = None
    if args.store_sample and sample_path is not None:
        ext = sample_path.suffix.lower()
        if ext not in (".wav", ".mp3", ".ogg", ".m4a"):
            ext = ".wav"
        sample_filename = f"{pack_id}.sample{ext}"
        atomic_copy_file(sample_path, out_dir / sample_filename)

    size_bytes = zip_path.stat().st_size
    meta = {
        "schemaVersion": SCHEMA_VERSION,
        "packId": pack_id,
        "displayName": display_name,
        "personId": person_id,
        "personName": person_name,
        "createdAtIso": created_at_iso,
        "clipCount": len(clips_map),
        "sizeBytes": size_bytes,
        "engine": args.engine,
        "sampleFilename": sample_filename,
    }
    meta_path = out_dir / f"{pack_id}.meta.json"
    atomic_write_bytes(meta_path, json.dumps(meta, indent=2, sort_keys=True).encode("utf-8"))
    return meta


def parse_args(argv: Optional[List[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Generate a RunTracker offline custom voice pack (.zip).")
    parser.add_argument("--person", required=True, help="Person's display name (e.g. 'Alex Kim').")
    parser.add_argument("--person-id", default=None, help="Optional stable slug for the person.")
    parser.add_argument("--name", required=True, help="Voice pack display name (e.g. 'Coach Alex').")
    parser.add_argument("--pack-id", default=None, help="Optional stable slug for the voice pack.")
    parser.add_argument("--sample", default=None, help="Path to reference voice sample (.wav/.mp3/.m4a/.ogg).")
    parser.add_argument("--ref-text", default="", help="Exact transcript of --sample (required for f5-tts).")
    parser.add_argument(
        "--engine",
        choices=("f5-tts", "chatterbox", "dry-run"),
        default="f5-tts",
        help="Synthesis backend (use dry-run for zero-ML CI/smoke tests).",
    )
    parser.add_argument("--out-dir", default="./voice_packs", help="Output directory for .zip and .meta.json.")
    parser.add_argument(
        "--store-sample",
        action="store_true",
        help="Opt-in: copy --sample into --out-dir and track it for deletion via /runtracker/admin.",
    )
    return parser.parse_args(argv)


def main(argv: Optional[List[str]] = None) -> int:
    try:
        args = parse_args(argv)
        meta = generate_pack(args)
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1
    print(json.dumps(meta, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
