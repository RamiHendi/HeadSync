package com.rhartworks.headsync

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class UdpSender {
    private var socket: DatagramSocket? = null
    private var address: InetAddress? = null
    private var port: Int = 4242
    @Volatile private var isRunning = false
    private var executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val bytes = ByteArray(48)
    private val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    fun start(ip: String, port: Int) {
        this.port = port
        if (executor.isShutdown) executor = Executors.newSingleThreadExecutor()
        executor.execute {
            try {
                socket?.close()
                address = InetAddress.getByName(ip)
                socket = DatagramSocket()
                isRunning = true
            } catch (e: Exception) {
                Log.e("HeadSync", "Network Error", e)
            }
        }
    }

    fun send(data: FloatArray) {
        if (!isRunning || executor.isShutdown) return
        val copy = data.copyOf()
        try {
            executor.execute {
                val s = socket ?: return@execute
                val a = address ?: return@execute
                buffer.clear()
                for (i in 0..5) buffer.putDouble(copy[i].toDouble())
                try { s.send(DatagramPacket(bytes, bytes.size, a, port)) } catch (e: Exception) {}
            }
        } catch (e: Exception) {}
    }

    fun stop() {
        isRunning = false
        if (executor.isShutdown) return
        executor.execute {
            try { socket?.close() } catch (e: Exception) {}
            socket = null
            address = null
        }
    }

    fun release() {
        isRunning = false
        executor.shutdown()
        try { socket?.close() } catch (e: Exception) {}
        socket = null
    }
}
