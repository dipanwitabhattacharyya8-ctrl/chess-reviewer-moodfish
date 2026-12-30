# Third-Party Notices — Moodfish 2.0.1

This app bundles or runs alongside the third-party software, models, and data listed below.

**Distribution requirement:** Any app shipping this engine package **must display these licence notices to its users** (e.g. in a Licences / Open-Source Notices screen) and **must offer the engine's full corresponding source code** to its users. The source of the third-party parts is at the addresses below; Moodfish's own source is kept by the app's owner (not published online).

---

## 1. Stockfish 19 (`libsf19_dotprod.so`, `libsf19_armv8.so`, `libsf19_net.so`)
- **Licence:** GNU General Public License v3.0 (`Stockfish-GPL-3.0.txt`)
- **Source:** `https://github.com/official-stockfish/Stockfish`
- **Exact version / tag:** `sf_19` (commit `edb0d9db6731067ec50ce619ff372b463bc4dd5d`), unmodified, built with `-DNNUE_EMBEDDING_OFF`
- **NNUE network:** `nn-1a298aa575a0.nnue` (shipped unmodified as `libsf19_net.so`, sha256 `1a298aa575a085434d29027978dc36867fe9c5bcea9376654b7a8eba1e52dfc2`)

## 2. Maia-3 79M, the old brain (`libmaia3_79m.so`), Maia-3 23M-ponder, thinking times (`libmaia3_23m_ponder.so`), and Maia-3 code / graphs
- **Licence:** GNU Affero General Public License v3.0 (`maia3-AGPL-3.0.txt`)
  - Per `https://github.com/CSSLab/maia3`, the code and weights are licensed under **AGPL-3.0**. (Note: the Hugging Face model card's mention of CC BY 4.0 covers the *Chessformer* paper only, not the code or weights.)
- **Code & graph source:** `https://github.com/CSSLab/maia3` (commit `1e13597c42d4858b7cfd7cfdae01e297263364b2`)
- **Graphs:** `maia3-79m-split-nopow.graph` and `maia3-23m-ponder-split-nopow.graph`.
- **Weights source:** `https://huggingface.co/UofTCSSLab/Maia3-79M` (file `maia3-79m.pt`, sha256 `3fc6181d5db789b45a15305732148757ae74efa3e0028e81ba335b462dac45c2`) and `https://huggingface.co/UofTCSSLab/Maia3-23M-ponder`. `libmaia3_23m.so` is an empty stand-in.
- **Training data attribution (from model card):** Lichess monthly game dumps, January 2023 – July 2025.
- **Programs:** `libmaia_sidecar.so`, `libmaia_sidecar_cpu.so`, `libmaia_ponder.so` and `libmaia_qnn_jni.so` run these weights.

## 3. ONNX Runtime 1.32.0 (`libonnxruntime.so`) and 1.29.0 for the AI chip (`libonnxruntime_qnn.so`)
- **Licence:** MIT License (`onnxruntime-LICENSE.txt`) and its third-party notices (`onnxruntime-ThirdPartyNotices.txt`)
- **Source:** Maven Central `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (`sha256 8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628`) and `com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0`

## 4. CPython 3.13.18 (`libpython3.13.so`, `libpymod_*.so`, `libmfpy_stdlib.so`, `libcrypto_python.so`, `libssl_python.so`, `libsqlite3_python.so`)
- **Licence:** Python Software Foundation License Version 2 (`Python-LICENSE.txt`)
- **Source:** `https://github.com/python/cpython` (tag `v3.13.18`, official Android build)

## 5. python-chess 1.11.2 (`chess/` inside `libmfpy_engine.so`)
- **Licence:** GNU General Public License v3.0 or later (`Stockfish-GPL-3.0.txt`)
- **Source:** `https://github.com/niklasf/python-chess` / PyPI `chess==1.11.2`
- **Note:** Shipped as-is.

## 6. Bundled chess data (`libmf_book.so`, `libmf_style.so`, `libmf_think_time.so`, `libmf_sample_book.so`)
- The owner's opening books, style settings and thinking-time table, and a hand-written sample book.

## 7. Moodfish engine code & native sidecar (`libstockfish.so`, `moodfish/` and `moodfish_engine.py` in `libmfpy_engine.so`, `libmaia_sidecar.so` C++ wrapper)
- Its source is kept by the app's owner (not published online).

## 8. Allie, the new brain (`liballie_sidecar.so`)
- **Licence:** MIT License (`Allie-MIT.txt`), for allie (commit `1cd7f7e`) with Moodfish's changes for this phone's processor.
- **Built with:** the Rust crates `shakmaty` 0.27.3 (GNU General Public License v3.0 or later, `Stockfish-GPL-3.0.txt`), `serde`, `serde_json` and `libc` (MIT or Apache-2.0), plus transitive runtime crates in `Cargo.lock` (`arrayvec`, `bitflags`, `btoi`, `itoa`, `memchr`, `nohash-hasher`, `num-traits`, `serde_core`, `zmij`).
- **Weights:** `assets/brain` (`model.safetensors`, `look.safetensors`, `strength.json`: Allie 2.2S, MIT); the app copies them into its own storage at the first start.

## 9. Qualcomm AI Engine Direct 2.42.0 (`libQnn*.so`), for the AI chip
- **Licence:** Qualcomm's own licence; not open source.
- **Source:** Maven Central `com.qualcomm.qti:qnn-runtime:2.42.0`

## 10. Google ML Kit text recognition 16.0.1 (`libmlkit_google_ocr_pipeline.so` and its models), reads the clocks and results
- **Licence:** Google's ML Kit terms, `https://developers.google.com/ml-kit/terms`; not open source.

## 11. AndroidX, Material and Kotlin runtime libraries (`overlay-reviewer/app/build.gradle`)
- **Licence:** Apache License 2.0, `https://www.apache.org/licenses/LICENSE-2.0`
- `androidx.core:core-ktx:1.15.0`
- `androidx.appcompat:appcompat:1.7.0`
- `com.google.android.material:material:1.12.0`
- `androidx.constraintlayout:constraintlayout:2.2.0`
- `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0`
- `androidx.lifecycle:lifecycle-runtime-ktx:2.8.7`
- Kotlin standard library (via `org.jetbrains.kotlin.android` 2.0.21 in `overlay-reviewer/build.gradle`)
