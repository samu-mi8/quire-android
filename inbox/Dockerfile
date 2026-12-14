FROM python:3.12-alpine

RUN apk add --no-cache tzdata \
    && adduser -D -u 1000 quire \
    && mkdir /data && chown quire /data

WORKDIR /app
COPY server.py ./

ENV QUIRE_DB=/data/inbox.db \
    QUIRE_PORT=8789 \
    TZ=Europe/Rome \
    PYTHONUNBUFFERED=1

USER quire
VOLUME /data
EXPOSE 8789
HEALTHCHECK --interval=30s --timeout=5s CMD wget -qO- http://127.0.0.1:8789/health || exit 1
CMD ["python", "server.py"]
