package dev.local.vizioremote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dev.local.vizioremote.ui.RemoteApp
import dev.local.vizioremote.ui.RemoteViewModel
import dev.local.vizioremote.ui.GatewayFactory

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.rgb(8, 14, 24)))
        window.decorView.systemUiVisibility = 0
        window.statusBarColor = android.graphics.Color.rgb(8, 14, 24)
        window.navigationBarColor = android.graphics.Color.rgb(8, 14, 24)
        val vm = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                RemoteViewModel(GatewayFactory.create(applicationContext, intent), GatewayFactory.discovery(applicationContext, intent)) as T
        })[RemoteViewModel::class.java]
        setContent { RemoteApp(vm) }
    }
}
