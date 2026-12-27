package com.chess.overlay

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton

class NoticesActivity : AppCompatActivity() {

    private val docs = listOf(
        "Third-Party Notices" to "licenses/THIRD_PARTY_NOTICES.md",
        "Stockfish GPL-3.0" to "licenses/Stockfish-GPL-3.0.txt",
        "Allie MIT (new brain)" to "licenses/Allie-MIT.txt",
        "Maia-3 AGPL-3.0" to "licenses/maia3-AGPL-3.0.txt",
        "ONNX Runtime MIT" to "licenses/onnxruntime-LICENSE.txt",
        "Python PSF" to "licenses/Python-LICENSE.txt"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.background))
            setPadding(pad, pad, pad, pad)
        }

        val header = TextView(this).apply {
            text = "Open-Source Notices & Licences"
            textSize = 20f
            setTextColor(getColor(R.color.text_primary))
            setPadding(0, 0, 0, (10 * density).toInt())
        }
        root.addView(header)

        val bodyView = TextView(this).apply {
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        docs.forEach { (title, assetPath) ->
            val btn = MaterialButton(this).apply {
                text = title
                isAllCaps = false
                textSize = 12f
                setOnClickListener {
                    bodyView.text = loadAssetText(assetPath)
                }
            }
            buttonRow.addView(btn)
        }
        root.addView(buttonRow)
        root.addView(bodyView)

        bodyView.text = loadAssetText(docs.first().second)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.background))
            addView(root)
            // On the scrolling view itself, so that no text slides under the clock and the icons.
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
                insets
            }
        })
    }

    /** The notices are written with Markdown's marks, which only get in the way here. */
    private fun plain(text: String) = text.replace("**", "").replace("`", "").replace(Regex("(?m)^#+ "), "").replace(Regex("(?m)^---$\\n?"), "")

    private fun loadAssetText(path: String): String {
        return try {
            val text = assets.open(path).bufferedReader().use { it.readText() }
            if (path.endsWith(".md")) plain(text) else text
        } catch (e: Exception) {
            "Failed to load $path: ${e.message}"
        }
    }
}
