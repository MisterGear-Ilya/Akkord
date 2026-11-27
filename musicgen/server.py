"""Local MusicGen bridge for Akkord. First run downloads facebook/musicgen-small."""
import base64
import io
import os
from flask import Flask, jsonify, request
import numpy as np
import soundfile as sf
import torch
from transformers import AutoProcessor, MusicgenForConditionalGeneration

MODEL_ID = os.environ.get("AKKORD_MUSICGEN_MODEL", "facebook/musicgen-small")
DEVICE = "cuda" if torch.cuda.is_available() else "cpu"
app = Flask(__name__)
print(f"Loading {MODEL_ID} on {DEVICE} ...", flush=True)
processor = AutoProcessor.from_pretrained(MODEL_ID)
model = MusicgenForConditionalGeneration.from_pretrained(MODEL_ID).to(DEVICE)
model.eval()

@app.get("/health")
def health():
    return jsonify({"ok": True, "model": MODEL_ID, "device": DEVICE})

@app.post("/generate")
def generate():
    data = request.get_json(force=True)
    prompt = str(data.get("prompt", "")).strip()
    seconds = max(5, min(30, int(data.get("duration", 12))))
    if not prompt:
        return jsonify({"error": "prompt is required"}), 400
    inputs = processor(text=[prompt], padding=True, return_tensors="pt").to(DEVICE)
    max_new_tokens = int(seconds * model.config.audio_encoder.frame_rate)
    with torch.inference_mode():
        audio = model.generate(**inputs, max_new_tokens=max_new_tokens, do_sample=True, guidance_scale=3)
    samples = audio[0, 0].detach().float().cpu().numpy()
    sample_rate = model.config.audio_encoder.sampling_rate
    buffer = io.BytesIO()
    sf.write(buffer, samples, sample_rate, format="WAV", subtype="PCM_16")
    return jsonify({"audioBase64": base64.b64encode(buffer.getvalue()).decode("ascii"), "format": "wav", "sampleRate": sample_rate})

if __name__ == "__main__":
    app.run(host="127.0.0.1", port=7861, threaded=False)
