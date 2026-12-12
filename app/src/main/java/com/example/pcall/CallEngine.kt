package com.example.pcall
import android.content.Context
import android.media.*
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.security.KeyPair

class CallEngine(private val ctx: Context, private val ui: Ui) {
    interface Ui { fun status(s: String); fun peers(l: List<String>); fun code(s: String) }
    private val SERVICE = "com.example.pcall"
    private val client = Nearby.getConnectionsClient(ctx)
    private val found = LinkedHashMap<String, String>()
    private lateinit var kp: KeyPair
    private var myName = ""; private var peer: String? = null; private var requester = false
    private var tx: Crypto.Chain? = null; private var rx: Crypto.Chain? = null
    private var seq = 0L
    @Volatile private var running = false
    private var rec: AudioRecord? = null; private var track: AudioTrack? = null
    private val RATE = 16000; private val FRAME = 640

    fun start(name: String) {
        myName = name; kp = Crypto.newKeyPair()
        val s = Strategy.P2P_POINT_TO_POINT
        client.startAdvertising(name, SERVICE, connCb, AdvertisingOptions.Builder().setStrategy(s).build())
        client.startDiscovery(SERVICE, discCb, DiscoveryOptions.Builder().setStrategy(s).build())
        ui.status("ادور على هواتف قريبة...")
    }
    fun call(i: Int) { requester = true; client.requestConnection(myName, found.keys.elementAt(i), connCb) }
    fun hangUp() { running = false; rec?.stop(); rec?.release(); track?.stop(); track?.release(); client.stopAllEndpoints(); ui.status("انتهت المكالمة") }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) { found[id] = i.endpointName; ui.peers(found.values.toList()) }
        override fun onEndpointLost(id: String) { found.remove(id); ui.peers(found.values.toList()) }
    }
    private val connCb = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, i: ConnectionInfo) { peer = id; client.acceptConnection(id, payCb) }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            if (r.status.isSuccess) {
                client.stopAdvertising(); client.stopDiscovery()
                client.sendPayload(id, Payload.fromBytes(byteArrayOf(1) + kp.public.encoded)); ui.status("اتصلنا، اسوي التشفير...")
            } else ui.status("فشل الاتصال")
        }
        override fun onDisconnected(id: String) { if (running) hangUp() }
    }
    private val payCb = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            val b = p.asBytes() ?: return
            if (b[0].toInt() == 1) onKey(b.copyOfRange(1, b.size)) else if (b[0].toInt() == 2) onAudio(b)
        }
        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) {}
    }
    private fun onKey(pub: ByteArray) {
        val secret = Crypto.shared(kp.private, pub)
        val me = if (requester) 0 else 1
        tx = Crypto.Chain(secret, me); rx = Crypto.Chain(secret, 1 - me)
        ui.code(Crypto.sas(kp.public.encoded, pub)); ui.status("مكالمة مشفرة شغالة")
        startAudio()
    }
    private fun startAudio() {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION; am.isSpeakerphoneOn = true
        val minR = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val minP = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @Suppress("MissingPermission")
        rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minR, FRAME * 2))
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minP, FRAME * 3)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
        running = true; track!!.play(); rec!!.startRecording()
        Thread {
            val buf = ByteArray(FRAME)
            while (running) {
                var n = 0
                while (n < FRAME && running) { val r = rec!!.read(buf, n, FRAME - n); if (r <= 0) break; n += r }
                if (n == FRAME) client.sendPayload(peer!!, Payload.fromBytes(byteArrayOf(2) + Crypto.seal(tx!!, seq++, buf)))
            }
        }.start()
    }
    private fun onAudio(b: ByteArray) {
        val pcm = Crypto.open(rx ?: return, b.copyOfRange(1, b.size)) ?: return
        track?.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
    }
}
