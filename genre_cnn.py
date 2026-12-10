
import numpy as np
import librosa
import torch
import torch.nn as nn
import torch.nn.functional as tnf
from huggingface_hub import PyTorchModelHubMixin

# ---- audio front-end: must be identical in training and inference ----
SR = 16000
N_FFT = 1024
HOP = 320              # 20 ms
N_MELS = 128
FMIN, FMAX = 20, 8000
DB_FLOOR = -80.0
CROP_FRAMES = 150      # 3.0 s

def logmel(y, sr=SR):
    S = librosa.feature.melspectrogram(y=np.asarray(y, dtype=np.float32), sr=sr, n_fft=N_FFT,
                                       hop_length=HOP, n_mels=N_MELS, fmin=FMIN, fmax=FMAX, power=2.0)
    db = librosa.power_to_db(S, ref=1.0, amin=1e-10, top_db=None)
    return np.maximum(db, DB_FLOOR).astype(np.float32)          # [mels, frames]

def mel_windows(m, hop=CROP_FRAMES // 2):
    # m: [mels, frames] (already normalised) -> [n_windows, 1, mels, CROP_FRAMES]
    return m.unfold(1, CROP_FRAMES, hop).permute(1, 0, 2).unsqueeze(1).contiguous()

class ConvBlock(nn.Module):
    def __init__(self, cin, cout, p_drop):
        super().__init__()
        self.net = nn.Sequential(
            nn.Conv2d(cin, cout, 3, padding=1, bias=False), nn.BatchNorm2d(cout), nn.ReLU(inplace=True),
            nn.Conv2d(cout, cout, 3, padding=1, bias=False), nn.BatchNorm2d(cout), nn.ReLU(inplace=True),
            nn.MaxPool2d(2), nn.Dropout2d(p_drop),
        )
    def forward(self, x):
        return self.net(x)

class GenreCNN(nn.Module, PyTorchModelHubMixin):
    def __init__(self, n_classes: int = 10, base_ch: int = 32, dropout: float = 0.4):
        super().__init__()
        c = [base_ch, base_ch * 2, base_ch * 4, base_ch * 8]
        self.features = nn.Sequential(
            ConvBlock(1, c[0], 0.05), ConvBlock(c[0], c[1], 0.10),
            ConvBlock(c[1], c[2], 0.15), ConvBlock(c[2], c[3], 0.20),
        )
        self.head = nn.Sequential(nn.Dropout(dropout), nn.Linear(c[3] * 2, n_classes))
    def forward(self, x):                       # x: [B, 1, mels, frames]
        h = self.features(x).mean(dim=2)        # average over frequency -> [B, C, T']
        h = torch.cat([h.mean(-1), h.amax(-1)], dim=1)   # time mean + time max
        return self.head(h)                     # logits

@torch.no_grad()
def predict_song(model, wave, mean, std, hop=CROP_FRAMES // 2, bs=256):
    # wave: 1-D float array, 16 kHz mono, any length >= ~1 s. Returns class probabilities.
    model.eval()
    dev = next(model.parameters()).device
    m = (torch.from_numpy(logmel(wave)) - mean) / std
    if m.shape[1] < CROP_FRAMES:
        m = tnf.pad(m, (0, CROP_FRAMES - m.shape[1]), value=(DB_FLOOR - mean) / std)
    x = mel_windows(m, hop)
    probs = [model(x[i:i + bs].to(dev)).float().softmax(-1).cpu() for i in range(0, len(x), bs)]
    return torch.cat(probs).mean(0).numpy()
