#!/usr/bin/env bash
# 自动下载 Android 端侧离线流式 ASR (zh-14M int8)、3D-Speaker 声纹模型及 sherpa-onnx AAR
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SHERPA_VER="${SHERPA_VER:-2.0.3}"

mkdir -p "$APP_DIR/app/libs" \
         "$APP_DIR/app/src/main/assets/asr-zh-14m" \
         "$APP_DIR/app/src/hub/assets/speaker-sv"

if [ ! -f "$APP_DIR/app/libs/sherpa-onnx.aar" ]; then
  echo "[1/3] Downloading sherpa-onnx-${SHERPA_VER}.aar ..."
  curl -fSL -o "$APP_DIR/app/libs/sherpa-onnx.aar" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/v${SHERPA_VER}/sherpa-onnx-${SHERPA_VER}.aar"
fi

if [ ! -f "$APP_DIR/app/src/main/assets/asr-zh-14m/encoder.int8.onnx" ]; then
  echo "[2/3] Downloading sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23 ..."
  TMP_DIR="$(mktemp -d)"
  curl -fSL -o "$TMP_DIR/zh14m.tar.bz2" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23.tar.bz2"
  tar -xjf "$TMP_DIR/zh14m.tar.bz2" -C "$TMP_DIR"
  SRC="$TMP_DIR/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23"
  cp "$SRC"/encoder-epoch-99-avg-1.int8.onnx "$APP_DIR/app/src/main/assets/asr-zh-14m/encoder.int8.onnx"
  cp "$SRC"/decoder-epoch-99-avg-1.onnx "$APP_DIR/app/src/main/assets/asr-zh-14m/decoder.onnx"
  cp "$SRC"/joiner-epoch-99-avg-1.int8.onnx "$APP_DIR/app/src/main/assets/asr-zh-14m/joiner.int8.onnx"
  cp "$SRC/tokens.txt" "$APP_DIR/app/src/main/assets/asr-zh-14m/tokens.txt"
  rm -rf "$TMP_DIR"
fi

if [ ! -f "$APP_DIR/app/src/hub/assets/speaker-sv/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx" ]; then
  echo "[3/3] Downloading 3D-Speaker CAM++ Chinese ONNX ..."
  curl -fSL -o "$APP_DIR/app/src/hub/assets/speaker-sv/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx" \
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
fi

echo "All on-device models are ready."
