package com.familyarchive.tv.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.familyarchive.core.i18n.localized
import com.familyarchive.tv.TvApp
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.pairing.DEFAULT_SERVER_URL

class MainActivity : ComponentActivity() {
    private lateinit var graph: TvGraph

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.localized())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph = (application as TvApp).graph
        setContent {
            TvTheme {
                TvRoot(graph)
                UpdateDialog(graph.updates)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // version.json is public, so a TV that is not paired yet also gets updates.
        graph.updates.check(graph.tokens.serverUrl ?: DEFAULT_SERVER_URL)
    }
}
