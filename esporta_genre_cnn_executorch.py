import json
from pathlib import Path

import torch
import torch.nn as nn
from safetensors.torch import load_file

from executorch.exir import to_edge_transform_and_lower
from executorch.backends.xnnpack.partition.xnnpack_partitioner import XnnpackPartitioner


ROOT = Path(__file__).resolve().parent
WEIGHTS = ROOT / "model.safetensors"
PREPROCESS = ROOT / "preprocess.json"
OUTPUT = ROOT / "genre_cnn.pte"


class ConvBlock(nn.Module):
    def __init__(self, cin: int, cout: int, p_drop: float):
        super().__init__()
        self.net = nn.Sequential(
            nn.Conv2d(cin, cout, 3, padding=1, bias=False),
            nn.BatchNorm2d(cout),
            nn.ReLU(inplace=True),
            nn.Conv2d(cout, cout, 3, padding=1, bias=False),
            nn.BatchNorm2d(cout),
            nn.ReLU(inplace=True),
            nn.MaxPool2d(2),
            nn.Dropout2d(p_drop),
        )

    def forward(self, x):
        return self.net(x)


class GenreCNN(nn.Module):
    def __init__(self, n_classes: int = 10, base_ch: int = 32, dropout: float = 0.4):
        super().__init__()
        c = [base_ch, base_ch * 2, base_ch * 4, base_ch * 8]
        self.features = nn.Sequential(
            ConvBlock(1, c[0], 0.05),
            ConvBlock(c[0], c[1], 0.10),
            ConvBlock(c[1], c[2], 0.15),
            ConvBlock(c[2], c[3], 0.20),
        )
        self.head = nn.Sequential(nn.Dropout(dropout), nn.Linear(c[3] * 2, n_classes))

    def forward(self, x):
        h = self.features(x).mean(dim=2)
        h = torch.cat([h.mean(-1), h.amax(-1)], dim=1)
        return self.head(h)


def main():
    for path in (WEIGHTS, PREPROCESS):
        if not path.is_file():
            raise FileNotFoundError(f"File mancante: {path}")

    with PREPROCESS.open("r", encoding="utf-8") as f:
        preprocess = json.load(f)
    if int(preprocess["sr"]) != 16000:
        raise ValueError("Il modello atteso richiede sample rate 16000 Hz.")
    if len(preprocess["labels"]) != 10:
        raise ValueError("La mappa delle etichette non contiene 10 generi.")

    print("PyTorch:", torch.__version__)
    print("Caricamento pesi SafeTensors...")
    model = GenreCNN()
    state = load_file(str(WEIGHTS), device="cpu")
    missing, unexpected = model.load_state_dict(state, strict=False)
    # PyTorch state dicts may omit num_batches_tracked without affecting inference.
    missing = [k for k in missing if not k.endswith("num_batches_tracked")]
    if missing or unexpected:
        raise RuntimeError(f"Pesi non compatibili. Missing={missing}; unexpected={unexpected}")
    model.eval()

    example = torch.zeros((1, 1, 128, 150), dtype=torch.float32)
    with torch.inference_mode():
        reference = model(example)
    if tuple(reference.shape) != (1, 10):
        raise RuntimeError(f"Output inatteso: {tuple(reference.shape)}")
    print("Verifica modello PyTorch: OK; output", tuple(reference.shape))

    print("Esportazione torch.export...")
    exported = torch.export.export(model, (example,))
    print("Conversione Edge + XNNPACK...")
    executorch_program = to_edge_transform_and_lower(
        exported,
        partitioner=[XnnpackPartitioner()],
    ).to_executorch()

    with OUTPUT.open("wb") as output_file:
        executorch_program.write_to_file(output_file)
    if not OUTPUT.is_file() or OUTPUT.stat().st_size == 0:
        raise RuntimeError("Il file .pte non è stato creato correttamente.")

    print()
    print("CONVERSIONE COMPLETATA")
    print("File:", OUTPUT)
    print("Dimensione:", f"{OUTPUT.stat().st_size:,}", "byte")
    print("Input atteso: [1, 1, 128, 150] float32")
    print("Output: 10 logits (l'ordine dei generi è in preprocess.json)")
    print("Nota: il log-mel e la normalizzazione restano da eseguire prima del modello.")


if __name__ == "__main__":
    main()
