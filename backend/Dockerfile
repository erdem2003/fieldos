# Cloud Run / Render compatible image. Listens on $PORT (default 8080).
FROM python:3.12-slim AS base
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 UV_COMPILE_BYTECODE=1
COPY --from=ghcr.io/astral-sh/uv:0.12 /uv /usr/local/bin/uv
WORKDIR /srv

COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev --no-install-project

COPY app ./app
RUN useradd --system --uid 10001 fieldos
USER fieldos

ENV PORT=8080
CMD ["sh", "-c", "/srv/.venv/bin/uvicorn app.main:create_app --factory --host 0.0.0.0 --port ${PORT}"]
