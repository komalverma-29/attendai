# AttendAI Face Service — Local Setup (Windows)

The face service is a lightweight Python Flask application that wraps the
[InsightFace](https://insightface.ai) ArcFace model via ONNX Runtime.
It runs entirely on CPU — no GPU, no Docker required.

---

## Prerequisites

| Requirement | Minimum version | Notes |
|-------------|----------------|-------|
| Python      | 3.10           | 3.11 or 3.12 recommended |
| pip         | 23.x           | Included with Python |
| Internet    | First run only | Models (~150 MB) download automatically |

> **No Docker required.** The service is a plain Python process.

---

## 1. Install dependencies

Open a PowerShell or Command Prompt window in the `face-service/` directory:

```powershell
cd c:\path\to\attend-ai\face-service

python -m venv .venv
.venv\Scripts\Activate.ps1

pip install -r requirements.txt
```

> On first install `onnxruntime` and `insightface` download prebuilt wheels.
> No compilation is required on Windows.

---

## 2. Start the service

```powershell
python face_service.py
```

Expected output:

```
2024-01-15T10:00:00 [INFO] face-service — Loading InsightFace model (buffalo_sc)…
2024-01-15T10:00:03 [INFO] face-service — InsightFace model 'buffalo_sc' loaded.
2024-01-15T10:00:03 [INFO] face-service — Starting AttendAI Face Service on 127.0.0.1:5050
 * Running on http://127.0.0.1:5050
```

On first run the `buffalo_sc` model (~150 MB) is downloaded automatically to
`%USERPROFILE%\.insightface\models\buffalo_sc\`. Subsequent starts are instant.

---

## 3. Verify the service is healthy

```powershell
Invoke-RestMethod -Uri http://localhost:5050/health
```

Expected response:

```json
{ "model": "buffalo_sc", "ready": true, "status": "ok" }
```

---

## 4. Configure the Java application

Add the following environment variable before starting the Spring Boot application:

```powershell
$env:ATTENDAI_FACE_ENGINE_URL = "http://localhost:5050"
```

Or set it permanently in your `.env` file (never commit this file):

```
ATTENDAI_FACE_ENGINE_URL=http://localhost:5050
```

When this variable is set, `InsightFaceFaceRecognitionEngine` activates automatically
and `MockFaceRecognitionEngine` is suppressed.

When the variable is absent or empty, the application falls back to
`MockFaceRecognitionEngine` (suitable for running tests without the Python service).

---

## 5. Optional configuration

| Environment variable     | Default       | Description |
|--------------------------|---------------|-------------|
| `ATTENDAI_FACE_ENGINE_URL` | *(unset)*   | URL of this service. Set to activate real engine. |
| `FACE_SERVICE_HOST`      | `127.0.0.1`   | Host/interface for the Flask server to bind to. |
| `FACE_SERVICE_PORT`      | `5050`        | Port for the Flask server. |
| `FACE_MODEL`             | `buffalo_sc`  | InsightFace model name. Use `buffalo_l` for higher accuracy (slower, ~400 MB). |

---

## 6. Production deployment

For production use `gunicorn` instead of the built-in Flask development server:

```powershell
pip install gunicorn
gunicorn -w 2 -b 0.0.0.0:5050 face_service:app
```

> On Windows, `waitress` is a better-supported alternative to `gunicorn`:
> ```powershell
> pip install waitress
> waitress-serve --host=0.0.0.0 --port=5050 face_service:app
> ```

Reverse-proxy with nginx or Caddy for TLS termination if the service is exposed
beyond localhost.

---

## 7. Test the embed endpoint manually

```powershell
# Encode a test image to base64
$bytes = [System.IO.File]::ReadAllBytes("C:\path\to\face.jpg")
$b64   = [System.Convert]::ToBase64String($bytes)
$body  = '{"image":"' + $b64 + '"}'

Invoke-RestMethod -Method Post -Uri http://localhost:5050/embed `
  -ContentType "application/json" -Body $body
```

Expected response:

```json
{ "embedding": [0.021, -0.013, ...], "face_count": 1 }
```

---

## 8. Troubleshooting

| Symptom | Cause | Fix |
|---------|-------|-----|
| `No module named 'insightface'` | venv not activated | Run `.venv\Scripts\Activate.ps1` |
| `No face detected` from `/embed` | Image too small or blurry | Use a clear, well-lit frontal photo |
| Java logs `Face service is unavailable` | Python service not running | Start `python face_service.py` |
| Model download fails | No internet on first run | Download `buffalo_sc` manually from [InsightFace releases](https://github.com/deepinsight/insightface/releases) |
| `onnxruntime` install fails | Old pip | Run `python -m pip install --upgrade pip` first |

---

## Model details

| Property | Value |
|----------|-------|
| Model name | `buffalo_sc` |
| Architecture | MobileNet + ArcFace |
| Embedding dimensions | 512 |
| Similarity metric | Cosine similarity |
| Download size | ~150 MB |
| Inference speed (CPU) | ~1–3 seconds per image |
| License | MIT |

The `buffalo_l` model (ResNet50 backbone) gives higher accuracy at the cost of
~400 MB download and 2–5 s inference time per image on CPU.
