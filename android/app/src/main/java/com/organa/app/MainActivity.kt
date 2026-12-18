package com.organa.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.organa.app.ui.OrganaApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { OrganaApp() }
        bench(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); bench(intent) }

    /** Bench mode: read the photos in files/bench and write what was read (tools/make_scan_bench.py). */
    private fun bench(i: android.content.Intent?) {
        if (i?.getBooleanExtra("asrbench", false) == true) {
            lifecycleScope.launch(Dispatchers.Default) { com.organa.app.engine.Data.load(applicationContext); com.organa.app.engine.SpeechBench.run(applicationContext) }
            return
        }
        if (i?.getBooleanExtra("bench", false) != true) return
        lifecycleScope.launch(Dispatchers.Default) {
            com.organa.app.engine.Data.load(applicationContext); com.organa.app.engine.LineReader.load(applicationContext)
            com.organa.app.engine.Scan.bench(applicationContext)
        }
    }
}
