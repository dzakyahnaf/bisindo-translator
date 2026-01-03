from flask import Flask, request, jsonify
from flask_cors import CORS
from PIL import Image
import io
import base64
import logging
import os

import torch
import torch.nn.functional as F
import torchvision.transforms as transforms
from torchvision.models import densenet121

# ============================
# Flask setup
# ============================
app = Flask(__name__)
CORS(app)

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

# ============================
# Model configuration
# ============================
MODEL_PATH = "mediapipe_densenet121_fused.pth"
DEVICE = torch.device("cuda" if torch.cuda.is_available() else "cpu")

CLASS_NAMES = []
model = None

# HARUS SAMA DENGAN TRAINING
DENSENET_FEATURES = 1024
MEDIAPIPE_FEATURES = 63
FUSED_FEATURE_SIZE = 1087

# ============================
# Custom DenseNet Fused Wrapper
# ============================
class DenseNetFused(torch.nn.Module):
    def __init__(self, base_model, classifier):
        super().__init__()
        self.features = base_model.features
        self.pool = torch.nn.AdaptiveAvgPool2d((1, 1))
        self.classifier = classifier

    def forward(self, x):
        x = self.features(x)
        x = F.relu(x, inplace=True)
        x = self.pool(x)
        x = torch.flatten(x, 1)  # (B, 1024)

        # 🔥 FAKE MediaPipe features (ZERO)
        batch_size = x.size(0)
        mediapipe_feat = torch.zeros(
            batch_size,
            MEDIAPIPE_FEATURES,
            device=x.device
        )

        # 🔗 CONCAT
        fused = torch.cat([x, mediapipe_feat], dim=1)  # (B, 1087)

        return self.classifier(fused)

# ============================
# Load model
# ============================
def load_densenet_model():
    global model, CLASS_NAMES
    try:
        if not os.path.exists(MODEL_PATH):
            raise FileNotFoundError(f"Model file not found: {MODEL_PATH}")

        logger.info(f"Loading model from {os.path.abspath(MODEL_PATH)}")

        checkpoint = torch.load(MODEL_PATH, map_location=DEVICE)

        CLASS_NAMES = checkpoint["classes"]
        logger.info(f"Classes loaded: {CLASS_NAMES}")

        base = densenet121(weights=None)

        classifier = torch.nn.Sequential(
            torch.nn.Linear(FUSED_FEATURE_SIZE, 512),
            torch.nn.ReLU(),
            torch.nn.Dropout(0.5),
            torch.nn.Linear(512, len(CLASS_NAMES))
        )

        model = DenseNetFused(base, classifier)
        model.load_state_dict(checkpoint["model_state"])

        model.to(DEVICE)
        model.eval()

        logger.info("DenseNet + MediaPipe fused model loaded successfully")
        return True

    except Exception as e:
        logger.error(f"Model load failed: {e}", exc_info=True)
        return False


if not load_densenet_model():
    model = None

# ============================
# Image preprocessing
# ============================
preprocess = transforms.Compose([
    transforms.Resize(256),
    transforms.CenterCrop(224),
    transforms.ToTensor(),
    transforms.Normalize(
        mean=[0.485, 0.456, 0.406],
        std=[0.229, 0.224, 0.225]
    )
])

# ============================
# Root endpoint
# ============================
@app.route('/')
def index():
    return jsonify({
        "message": "Flask AI Server Running",
        "endpoints": {
            "POST": "/predict",
            "GET": "/health"
        }
    })

# ============================
# Predict
# ============================
@app.route('/predict', methods=['POST'])
def predict():
    if model is None:
        return jsonify({'success': False, 'error': 'Model not loaded'}), 503

    try:
        if 'image' in request.files:
            image = Image.open(request.files['image'].stream)
        elif request.is_json:
            data = request.get_json()
            image_data = data['image_data']
            if 'base64,' in image_data:
                image_data = image_data.split('base64,')[1]
            image = Image.open(io.BytesIO(base64.b64decode(image_data)))
        else:
            return jsonify({'success': False, 'error': 'No image provided'}), 400

        if image.mode != 'RGB':
            image = image.convert('RGB')

        x = preprocess(image).unsqueeze(0).to(DEVICE)

        with torch.no_grad():
            out = model(x)
            probs = F.softmax(out[0], dim=0)

        predictions = [
            {'label': CLASS_NAMES[i], 'confidence': float(probs[i])}
            for i in range(len(CLASS_NAMES))
        ]
        predictions.sort(key=lambda x: x['confidence'], reverse=True)

        return jsonify({
            'success': True,
            'top_prediction': predictions[0],
            'predictions': predictions
        })

    except Exception as e:
        logger.error(f"Prediction error: {e}", exc_info=True)
        return jsonify({'success': False, 'error': str(e)}), 500

# ============================
# Health
# ============================
@app.route('/health')
def health():
    return jsonify({
        'status': 'healthy',
        'model_loaded': model is not None,
        'num_classes': len(CLASS_NAMES),
        'device': str(DEVICE)
    })

# ============================
# Run
# ============================
if __name__ == '__main__':
    app.run(host='0.0.0.0', port=5000, debug=True)
