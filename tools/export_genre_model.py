"""Rebuild app/src/main/assets/genre_cnn.ptl from the original GTZAN files.

Place genre_cnn.py and model.safetensors next to this script, then run:
    python export_genre_model.py
Requires PyTorch and safetensors. The generated Lite archive is the one
consumed by the Android app's PyTorch Android Lite runtime.
"""
from pathlib import Path

import torch
from safetensors.torch import load_file
from torch.utils.mobile_optimizer import optimize_for_mobile

from genre_cnn import GenreCNN

ROOT = Path(__file__).resolve().parents[1]
WEIGHTS = Path(__file__).with_name("model.safetensors")
OUTPUT = ROOT / "app" / "src" / "main" / "assets" / "genre_cnn.ptl"


def main() -> None:
    model = GenreCNN().eval()
    model.load_state_dict(load_file(str(WEIGHTS)), strict=True)
    example = torch.zeros(1, 1, 128, 150, dtype=torch.float32)
    traced = torch.jit.trace(model, example)
    mobile = optimize_for_mobile(traced)
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    mobile._save_for_lite_interpreter(str(OUTPUT))
    print(f"Saved {OUTPUT} ({OUTPUT.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
