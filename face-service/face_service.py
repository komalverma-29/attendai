"""
AttendAI Face Recognition Service
===================================
Self-hosted Python microservice backed by InsightFace (ArcFace model) + ONNX Runtime.
Runs on CPU without Docker or any external paid API.

Endpoints
---------
GET  /health           → {"status":"ok","model":...}
POST /embed            → extract embedding from one image
POST /recognize        → compare query image against stored embeddings

Usage
-----
  pip install -r requirements.txt
  python face_service.py

The service starts on http://localhost:5050 by default.
Override with --host / --port arguments or env vars FACE_SERVICE_HOST / FACE_SERVICE_PORT.
"""

import argparse
import base64
import io
import logging
import os
import sys
from typing import Optional

import numpy as np
from flask import Flask, jsonify, request

# ---------------------------------------------------------------------------
# Configure logging early so import errors are visible
# ---------------------------------------------------------------------------
logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s — %(message)s",
    datefmt="%Y-%m-%dT%H:%M:%S",
)
logger = logging.getLogger("face-service")

# ---------------------------------------------------------------------------
# InsightFace + OpenCV imports (fail fast with helpful message)
# ---------------------------------------------------------------------------
try:
    import cv2
    import insightface
    from insightface.app import FaceAnalysis
except ImportError as exc:
    logger.error(
        "Required packages not installed. Run:  pip install insightface onnxruntime opencv-python\n"
        f"ImportError: {exc}"
    )
    sys.exit(1)

# ---------------------------------------------------------------------------
# App / model initialisation
# ---------------------------------------------------------------------------
app = Flask(__name__)

# FaceAnalysis wraps detection (RetinaFace) + recognition (ArcFace W600K_R50).
# Models are downloaded once to ~/.insightface/models/ on first run.
face_app: Optional[FaceAnalysis] = None


def _load_model() -> FaceAnalysis:
    """Load InsightFace model. Called once at startup."""
    logger.info("Loading InsightFace model (buffalo_sc — lightweight CPU model)…")
    # buffalo_sc: small, fast, runs on CPU; buffalo_l is more accurate but heavier.
    # Change to 'buffalo_l' for higher accuracy at the cost of speed.
    model_name = os.environ.get("FACE_MODEL", "buffalo_sc")
    fa = FaceAnalysis(
        name=model_name,
        providers=["CPUExecutionProvider"],
    )
    fa.prepare(ctx_id=0, det_size=(640, 640))
    logger.info("InsightFace model '%s' loaded.", model_name)
    return fa


# ---------------------------------------------------------------------------
# Utility helpers
# ---------------------------------------------------------------------------

def _decode_image(b64_or_bytes: str) -> np.ndarray:
    """
    Accept image as:
    - Base64-encoded string (from JSON body)
    - Raw bytes from multipart upload (handled by caller)
    Returns a BGR NumPy array suitable for InsightFace.
    """
    raw = base64.b64decode(b64_or_bytes)
    buf = np.frombuffer(raw, dtype=np.uint8)
    img = cv2.imdecode(buf, cv2.IMREAD_COLOR)
    if img is None:
        raise ValueError("Could not decode image bytes — unsupported format or corrupt data.")
    return img


def _extract_faces(img: np.ndarray) -> list:
    """Return detected faces from the image. Each face has .normed_embedding (float32 array)."""
    global face_app
    if face_app is None:
        raise RuntimeError("Face model is not initialised.")
    return face_app.get(img)


def _cosine_similarity(a: np.ndarray, b: np.ndarray) -> float:
    """Cosine similarity between two embedding vectors. Result in [-1, 1]."""
    a_norm = np.linalg.norm(a)
    b_norm = np.linalg.norm(b)
    if a_norm == 0.0 or b_norm == 0.0:
        return 0.0
    return float(np.dot(a, b) / (a_norm * b_norm))


# ---------------------------------------------------------------------------
# Endpoints
# ---------------------------------------------------------------------------

@app.get("/health")
def health():
    return jsonify({
        "status": "ok",
        "model": os.environ.get("FACE_MODEL", "buffalo_sc"),
        "ready": face_app is not None,
    })


@app.post("/embed")
def embed():
    """
    Extract the face embedding from one image.

    Request JSON:
        { "image": "<base64-encoded image>" }

    Response 200:
        {
          "embedding": [512 floats],
          "face_count": 1
        }

    Error cases:
        400  — no face detected, multiple faces, corrupt image
        500  — model error
    """
    data = request.get_json(force=True, silent=True) or {}
    image_b64 = data.get("image")
    if not image_b64:
        return jsonify({"error": "Missing 'image' field (base64-encoded image expected)"}), 400

    try:
        img = _decode_image(image_b64)
    except (ValueError, Exception) as exc:
        return jsonify({"error": f"Failed to decode image: {exc}"}), 400

    try:
        faces = _extract_faces(img)
    except RuntimeError as exc:
        return jsonify({"error": str(exc)}), 500

    if len(faces) == 0:
        return jsonify({"error": "No face detected in the image."}), 400

    if len(faces) > 1:
        return jsonify({
            "error": f"Multiple faces detected ({len(faces)}). "
                     f"Submit an image with exactly one face.",
            "face_count": len(faces),
        }), 400

    embedding = faces[0].normed_embedding.tolist()  # 512-dim float list
    logger.debug("Embedding extracted — %d dimensions.", len(embedding))

    return jsonify({
        "embedding": embedding,
        "face_count": 1,
    })


@app.post("/recognize")
def recognize():
    """
    Compare a query image against a list of stored embeddings.

    Request JSON:
        {
          "image": "<base64-encoded query image>",
          "candidates": [
            {
              "embedding":       [512 floats],
              "face_profile_id": 5,
              "face_image_id":   10,
              "person_id":       101
            },
            ...
          ],
          "threshold": 0.35          # optional, default 0.35 (cosine similarity)
        }

    Note: threshold here is *cosine similarity* (0.0–1.0, higher = more similar).
          The Java side maps this against its own configurable threshold.

    Response 200:
        {
          "matched":        true,
          "person_id":      101,
          "face_profile_id": 5,
          "face_image_id":  10,
          "confidence":     0.87    # cosine similarity of best match
        }

    No-match response:
        { "matched": false, "confidence": 0.21 }
    """
    data = request.get_json(force=True, silent=True) or {}
    image_b64 = data.get("image")
    candidates = data.get("candidates", [])
    threshold = float(data.get("threshold", 0.35))

    if not image_b64:
        return jsonify({"error": "Missing 'image' field."}), 400

    try:
        img = _decode_image(image_b64)
    except Exception as exc:
        return jsonify({"error": f"Failed to decode image: {exc}"}), 400

    try:
        faces = _extract_faces(img)
    except RuntimeError as exc:
        return jsonify({"error": str(exc)}), 500

    if len(faces) == 0:
        return jsonify({"matched": False, "confidence": 0.0, "reason": "no_face_detected"})

    # Use the most prominent face (highest detection score)
    query_face = max(faces, key=lambda f: f.det_score)
    query_emb = query_face.normed_embedding

    if not candidates:
        return jsonify({"matched": False, "confidence": 0.0})

    best_sim = -1.0
    best_candidate = None

    for cand in candidates:
        emb_list = cand.get("embedding")
        if not emb_list:
            continue
        cand_emb = np.array(emb_list, dtype=np.float32)
        sim = _cosine_similarity(query_emb, cand_emb)
        if sim > best_sim:
            best_sim = sim
            best_candidate = cand

    if best_candidate is None or best_sim < threshold:
        logger.debug("No match — best cosine similarity: %.4f (threshold: %.4f)", best_sim, threshold)
        return jsonify({"matched": False, "confidence": round(float(best_sim), 4)})

    logger.info(
        "Match — personId=%s faceProfileId=%s confidence=%.4f",
        best_candidate.get("person_id"),
        best_candidate.get("face_profile_id"),
        best_sim,
    )
    return jsonify({
        "matched":         True,
        "person_id":       best_candidate.get("person_id"),
        "face_profile_id": best_candidate.get("face_profile_id"),
        "face_image_id":   best_candidate.get("face_image_id"),
        "confidence":      round(float(best_sim), 4),
    })


# ---------------------------------------------------------------------------
# Startup
# ---------------------------------------------------------------------------

def parse_args():
    p = argparse.ArgumentParser(description="AttendAI Face Recognition Service")
    p.add_argument("--host", default=os.environ.get("FACE_SERVICE_HOST", "127.0.0.1"))
    p.add_argument("--port", type=int, default=int(os.environ.get("FACE_SERVICE_PORT", 5050)))
    return p.parse_args()


if __name__ == "__main__":
    args = parse_args()
    face_app = _load_model()
    logger.info("Starting AttendAI Face Service on %s:%d", args.host, args.port)
    # Use threaded=True for concurrent requests in development.
    # In production, run with gunicorn: gunicorn -w 2 -b 0.0.0.0:5050 face_service:app
    app.run(host=args.host, port=args.port, threaded=True)
