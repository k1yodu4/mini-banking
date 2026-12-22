# =============================================================================
# Dockerfile for Python FastAPI CCCD OCR Service (Port 8090 - Internal Only)
# Build context: services/ocr-service
# =============================================================================

FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

RUN apt-get update && apt-get install -y --no-install-recommends \
        libglib2.0-0 \
        libsm6 \
        libxext6 \
        libxrender1 \
        libgomp1 \
        libgl1 \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r ocruser && useradd -r -g ocruser -m ocruser

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir --upgrade pip \
    && pip install --no-cache-dir -r requirements.txt

COPY main.py .
RUN chown -R ocruser:ocruser /app

USER ocruser
# Pre-cache RapidOCR & VietOCR weights during build on Server Admin (non-fatal if offline)
RUN python -c "from rapidocr_onnxruntime import RapidOCR; RapidOCR(); from vietocr.tool.config import Cfg; from vietocr.tool.predictor import Predictor; c = Cfg.load_config_from_name('vgg_transformer'); c['device']='cpu'; Predictor(c)" || true

EXPOSE 8090

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8090"]
