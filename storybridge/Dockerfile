FROM python:3.12-slim

WORKDIR /app

RUN pip install --no-cache-dir uv

COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-dev

COPY story_bridge ./story_bridge

EXPOSE 8080

CMD ["uv", "run", "--no-dev", "uvicorn", "story_bridge.main:app", "--host", "0.0.0.0", "--port", "8080"]
