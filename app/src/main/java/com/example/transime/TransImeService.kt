package com.example.transime

import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class SettingsActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 50, 50, 50)
        }
        val prefs = getSharedPreferences("ime_prefs", Context.MODE_PRIVATE)
        val etUrl = EditText(this).apply {
            hint = "API 地址 (如 https://api.openai.com/v1/chat/completions)"
            setText(prefs.getString("url", "https://api.openai.com/v1/chat/completions"))
        }
        val etKey = EditText(this).apply {
            hint = "API Key"
            setText(prefs.getString("key", ""))
        }
        val etModel = EditText(this).apply {
            hint = "模型 (如 gpt-4o-mini)"
            setText(prefs.getString("model", "gpt-4o-mini"))
        }
        val btnSave = Button(this).apply {
            text = "保存"
            setOnClickListener {
                prefs.edit()
                    .putString("url", etUrl.text.toString())
                    .putString("key", etKey.text.toString())
                    .putString("model", etModel.text.toString())
                    .apply()
                Toast.makeText(this@SettingsActivity, "已保存", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        layout.addView(TextView(this).apply { text = "Base URL:" })
        layout.addView(etUrl)
        layout.addView(TextView(this).apply { text = "API Key:" })
        layout.addView(etKey)
        layout.addView(TextView(this).apply { text = "模型:" })
        layout.addView(etModel)
        layout.addView(btnSave)
        setContentView(layout)
    }
}

class TransImeService : InputMethodService() {
    private var panelView: LinearLayout? = null
    private var resultText: TextView? = null
    private var sourceText = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        
        panelView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(20, 20, 20, 20)
        }
        resultText = TextView(this).apply {
            textSize = 18f
            text = "等待翻译..."
        }
        val fillBtn = Button(this).apply {
            text = "填入输入框"
            setOnClickListener { fillResult() }
        }
        val cancelBtn = Button(this).apply {
            text = "取消"
            setOnClickListener { panelView?.visibility = View.GONE }
        }
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(fillBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        panelView?.addView(resultText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300))
        panelView?.addView(btnRow)

        root.addView(panelView)
        root.addView(createKeyboard())
        return root
    }

    private fun createKeyboard(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFD1D3D9.toInt())
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val btnTranslate = Button(this@TransImeService).apply {
                text = "🌐 翻译 (中⇄越)"
                setOnClickListener { startTranslate() }
            }
            val btnSettings = Button(this@TransImeService).apply {
                text = "⚙️设置"
                setOnClickListener {
                    val intent = Intent(this@TransImeService, SettingsActivity::class.java)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
            }
            addView(btnTranslate, LinearLayout.LayoutParams(0, 120, 1f))
            addView(btnSettings, LinearLayout.LayoutParams(180, 120))
        }
        root.addView(toolbar)

        val keys = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        for (row in keys) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = row.length.toFloat()
            }
            for (char in row) {
                val btn = Button(this@TransImeService).apply {
                    text = char.toString()
                    setOnClickListener { currentInputConnection?.commitText(char.toString(), 1) }
                }
                rowLayout.addView(btn, LinearLayout.LayoutParams(0, 120, 1f))
            }
            root.addView(rowLayout)
        }

        val bottomLayout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val delBtn = Button(this@TransImeService).apply {
            text = "⌫"
            setOnClickListener { currentInputConnection?.deleteSurroundingText(1, 0) }
        }
        val spaceBtn = Button(this@TransImeService).apply {
            text = "空格"
            setOnClickListener { currentInputConnection?.commitText(" ", 1) }
        }
        val enterBtn = Button(this@TransImeService).apply {
            text = "↵"
            setOnClickListener { currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)) }
        }
        bottomLayout.addView(delBtn, LinearLayout.LayoutParams(120, 120))
        bottomLayout.addView(spaceBtn, LinearLayout.LayoutParams(0, 120, 1f))
        bottomLayout.addView(enterBtn, LinearLayout.LayoutParams(120, 120))
        root.addView(bottomLayout)
        return root
    }

    private fun startTranslate() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString()
        sourceText = if (!selected.isNullOrBlank()) selected else (ic.getTextBeforeCursor(1000, 0)?.toString() ?: "")
        if (sourceText.isBlank()) {
            Toast.makeText(this, "输入框里没有内容", Toast.LENGTH_SHORT).show()
            return
        }

        panelView?.visibility = View.VISIBLE
        resultText?.text = "正在翻译..."

        val prefs = getSharedPreferences("ime_prefs", Context.MODE_PRIVATE)
        val url = prefs.getString("url", "") ?: ""
        val key = prefs.getString("key", "") ?: ""
        val model = prefs.getString("model", "gpt-4o-mini") ?: ""

        if (url.isBlank() || key.isBlank()) {
            resultText?.text = "错误：请先点击右上角齿轮设置 API Key 和地址"
            return
        }

        val prompt = "你是一个翻译引擎。自动判断用户输入的语言，如果是中文则翻译成越南语，如果是越南语则翻译成中文。只输出译文，不要任何解释。"

        Thread {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $key")
                conn.doOutput = true

                val body = JSONObject().apply {
                    put("model", model)
                    put("messages", JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", prompt))
                        put(JSONObject().put("role", "user").put("content", sourceText))
                    })
                }
                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }

                if (conn.responseCode == 200) {
                    val response = conn.inputStream.bufferedReader().readText()
                    val res = JSONObject(response).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
                    mainHandler.post { resultText?.text = res }
                } else {
                    mainHandler.post { resultText?.text = "请求失败: HTTP ${conn.responseCode}" }
                }
            } catch (e: Exception) {
                mainHandler.post { resultText?.text = "出错: ${e.message}" }
            }
        }.start()
    }

    private fun fillResult() {
        val result = resultText?.text?.toString() ?: return
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrBlank()) {
            ic.commitText(result, 1)
        } else {
            ic.deleteSurroundingText(sourceText.length, 0)
            ic.commitText(result, 1)
        }
        panelView?.visibility = View.GONE
    }
}
