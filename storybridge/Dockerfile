ARG PYTHON_IMAGE=python:3.12-slim
FROM ${PYTHON_IMAGE}

WORKDIR /app

ARG PIP_INDEX_URL=
ARG UV_DEFAULT_INDEX=
ENV PIP_INDEX_URL=${PIP_INDEX_URL} \
    UV_DEFAULT_INDEX=${UV_DEFAULT_INDEX}

COPY pyproject.toml uv.lock ./
COPY story_bridge ./story_bridge

RUN if [ -n "$PIP_INDEX_URL" ]; then \
      pip install --no-cache-dir -i "$PIP_INDEX_URL" . ; \
    else \
      pip install --no-cache-dir uv && uv sync --frozen --no-dev ; \
    fi

EXPOSE 8080

CMD ["sh", "-c", "if [ -x /app/.venv/bin/uvicorn ]; then exec /app/.venv/bin/uvicorn story_bridge.main:app --host 0.0.0.0 --port 8080; else exec uvicorn story_bridge.main:app --host 0.0.0.0 --port 8080; fi"]
