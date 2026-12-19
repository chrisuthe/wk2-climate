package com.wk2.climate.app

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.wk2.climate.ui.chrome.Connectivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Bluetooth on/off and whether a Wi-Fi or cellular network is up, for the
 * status bar. Anything the platform refuses to tell us stays null and is
 * drawn faint rather than guessed. [stop] unregisters everything.
 */
class ConnectivityWatch(private val context: Context) {

    private val _state = MutableStateFlow(Connectivity())
    val state: StateFlow<Connectivity> = _state

    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()
    private var btReceiver: BroadcastReceiver? = null

    fun start() {
        watchTransport(NetworkCapabilities.TRANSPORT_WIFI) { up -> _state.update { it.copy(wifi = up) } }
        watchTransport(NetworkCapabilities.TRANSPORT_CELLULAR) { up -> _state.update { it.copy(cellular = up) } }
        watchBluetooth()
    }

    fun stop() {
        callbacks.forEach { runCatching { cm?.unregisterNetworkCallback(it) } }
        callbacks.clear()
        btReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        btReceiver = null
    }

    private fun watchTransport(transport: Int, onChange: (Boolean) -> Unit) {
        val cm = cm ?: return
        // A transport can carry several networks at once; it is up while any is.
        val up = mutableSetOf<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(up) { up += network; onChange(true) }
            }

            override fun onLost(network: Network) {
                synchronized(up) { up -= network; onChange(up.isNotEmpty()) }
            }
        }
        // Before registering: the callback runs on another thread and may report first.
        onChange(false)
        try {
            cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(transport).build(), callback)
            callbacks += callback
        } catch (e: SecurityException) {
            Log.w(TAG, "network state for transport $transport not readable", e)
        }
    }

    private fun watchBluetooth() {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        fun read() = try {
            adapter.isEnabled
        } catch (e: SecurityException) {
            null
        }
        _state.update { it.copy(bluetooth = read()) }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val s = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                _state.update { it.copy(bluetooth = s == BluetoothAdapter.STATE_ON) }
            }
        }
        try {
            context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
            btReceiver = receiver
        } catch (e: SecurityException) {
            Log.w(TAG, "bluetooth state not readable", e)
        }
    }

    private companion object {
        const val TAG = "ConnectivityWatch"
    }
}
