FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PORT=8080
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app.py vision.py ./
# Built landing site (web/dist) and the signed demo APK, staged by deploy.sh. Neither contains a key.
COPY site/ ./site/
COPY downloads/ ./downloads/
RUN useradd --uid 10001 --no-create-home glimpse
USER glimpse
CMD exec uvicorn app:app --host 0.0.0.0 --port ${PORT} --proxy-headers --no-server-header
