FROM node:22-alpine

WORKDIR /app

COPY --chown=node:node web/package.json web/server.mjs /app/web/
COPY --chown=node:node web/lib /app/web/lib
COPY --chown=node:node web/public /app/web/public

USER node

ENV PORT=4475 \
    HOST=0.0.0.0 \
    BASE_PATH=/runtracker \
    APK_DIR=/apks \
    VOICE_PACKS_DIR=/voice_packs

EXPOSE 4475

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
    CMD ["node", "-e", "fetch('http://127.0.0.1:' + (process.env.PORT || 4475) + '/healthz').then(r => process.exit(r.ok ? 0 : 1)).catch(() => process.exit(1))"]

CMD ["node", "/app/web/server.mjs"]
