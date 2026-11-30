# Sherpa-ONNX Kotlin TTS binding

`app/src/main/kotlin/com/k2fsa/sherpa/onnx/Tts.kt` is copied unchanged from:
https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.2/sherpa-onnx/kotlin-api/Tts.kt

Upstream copyright notices are retained. The Apache-2.0 license is included in
`app/src/main/assets/callai-tts/LICENSE.sherpa-onnx.txt`.

The exact native libraries and Matcha model assets are prepared from a pinned
upstream APK, using the SHA-256 and immutable Hugging Face revision recorded in
`gradle/callai-embedded-tts.json`. The model's original README is included in the
application assets. The build cache is excluded from Git; the final APK includes
the runtime and model and does not need an external TTS application.

The ONNX Runtime MIT license is retained in
`app/src/main/assets/callai-tts/LICENSE.onnxruntime.txt` (upstream:
https://github.com/microsoft/onnxruntime/blob/main/LICENSE).
