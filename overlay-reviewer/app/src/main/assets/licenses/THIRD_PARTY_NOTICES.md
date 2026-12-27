# Third-Party Notices — Moodfish Android Engine v3

This package bundles or runs alongside the third-party software, models, and data listed below.

**Distribution requirement:** Any app shipping this engine package **must display these licence notices to its users** (e.g. in a Licences / Open-Source Notices screen) and **must offer the engine's full corresponding source code** to its users. The full source archive for this build is prepared in `source/` next to the hand-off folder (not published online).

---

## 1. Stockfish 19 (`libsf19_dotprod.so`, `libsf19_armv8.so`, `libsf19_net.so`)
- **Licence:** GNU General Public License v3.0 (`Stockfish-GPL-3.0.txt`)
- **Source:** `https://github.com/official-stockfish/Stockfish`
- **Exact version / tag:** `sf_19` (commit `edb0d9db6731067ec50ce619ff372b463bc4dd5d`), unmodified, built with `-DNNUE_EMBEDDING_OFF`
- **NNUE network:** `nn-1a298aa575a0.nnue` (shipped unmodified as `libsf19_net.so`, sha256 `1a298aa575a085434d29027978dc36867fe9c5bcea9376654b7a8eba1e52dfc2`)

## 2. Maia-3 23M weights (`libmaia3_23m.so`) and Maia-3 code / graphs (`libmaia_sidecar.so`)
- **Licence:** GNU Affero General Public License v3.0 (`maia3-AGPL-3.0.txt`)
  - Per `https://github.com/CSSLab/maia3`, the code and weights are licensed under **AGPL-3.0**. (Note: the Hugging Face model card's mention of CC BY 4.0 covers the *Chessformer* paper only, not the code or weights.)
- **Code & graph source:** `https://github.com/CSSLab/maia3` (commit `1e13597c42d4858b7cfd7cfdae01e297263364b2`)
- **Bundled graphs inside `libmaia_sidecar.so` (`graphs.S.in`):** both the **Maia-3 23M** graph and the **Maia-3 5M** graph are compiled into `libmaia_sidecar.so` (even though only the 23M weights are shipped as `libmaia3_23m.so`).
- **Weights source:** `https://huggingface.co/UofTCSSLab/Maia3-23M` (revision `51a0145a8178046f7de23119160b136672deeb2b`, file `maia3-23m.pt`, sha256 `bce6cd1af5f0399ac7eed33fabb7a6a2ef6193662c2740f262bf93af7bfb3569`)
- **Training data attribution (from model card):** Lichess monthly game dumps, January 2023 – July 2025.
- **Process boundary:** `libmaia_sidecar.so` is launched as a standalone executable via `subprocess.Popen` (JSON lines over stdin/stdout) and is never loaded into the Python process.

## 3. ONNX Runtime 1.32.0 (`libonnxruntime.so`)
- **Licence:** MIT License (`onnxruntime-LICENSE.txt`) and its third-party notices (`onnxruntime-ThirdPartyNotices.txt`)
- **Source:** Maven Central `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` (`sha256 8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628`)

## 4. CPython 3.13.18 (`libpython3.13.so`, `libpymod_*.so`, `libmfpy_stdlib.so`, `libcrypto_python.so`, `libssl_python.so`, `libsqlite3_python.so`)
- **Licence:** Python Software Foundation License Version 2 (`Python-LICENSE.txt`)
- **Source:** `https://github.com/python/cpython` (tag `v3.13.18`, official Android build)

## 5. python-chess 1.11.2 (`chess/` inside `libmfpy_engine.so`)
- **Licence:** GNU General Public License v3.0 or later (`Stockfish-GPL-3.0.txt`)
- **Source:** `https://github.com/niklasf/python-chess` / PyPI `chess==1.11.2`
- **Note:** Shipped as-is in v3 (a future swap plan is documented in `docs/android-release/PYTHON-CHESS.md`).

## 6. Bundled chess data (`libmf_sample_book.so`)
- **`libmf_sample_book.so`:** hand-written placeholder opening book bundled from `data/sample_book.json`.
- **Excluded private data:** `libmf_book.so`, `libmf_style.so`, and `libmf_think_time.so` are **not** included in this package or its release assets. At run time the engine falls back to `libmf_sample_book.so` and built-in default style/timing parameters.

## 7. Moodfish engine code & native sidecar (`libstockfish.so`, `moodfish/` and `moodfish_engine.py` in `libmfpy_engine.so`, `libmaia_sidecar.so` C++ wrapper)
- Source code is included in the accompanying `source/` archive (provided for distribution alongside this build; not published publicly).

## 8. Allie, the new brain (`liballie_sidecar.so`)
- **Licence:** MIT License (`Allie-MIT.txt`), for allie (commit `1cd7f7e`) with Moodfish's changes for this phone's processor.
- **Built with:** the Rust crates `shakmaty` 0.27 (GNU General Public License v3.0 or later, `Stockfish-GPL-3.0.txt`), `serde`, `serde_json` and `libc` (MIT or Apache-2.0).
- **Weights:** not part of the app; they arrive as a brain file or from the PC.
