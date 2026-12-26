FROM python:3.12-slim
WORKDIR /app
COPY src/ ./src/
COPY server/ ./server/
COPY web/ ./web/
ENV PORT=8765
EXPOSE 8765
CMD ["python3", "server/app.py"]
