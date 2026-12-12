package com.example.pcall
import android.content.Context
import android.media.*
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyPair

class CallEngine(private val ctx: Context, private val ui: Ui) {
    interface Ui {
        fun status(s: String); fun peers(l: List<String>); fun code(s: String)
        fun askUpdate(yes: () -> Unit); fun install(f: File)
    }
    private val SERVICE = "com.example.pcall"
    private val client = Nearby.getConnectionsClient(ctx)
    private val found = LinkedHashMap<String, String>()
    private lateinit var kp: KeyPair
    private var myName = ""; private var peer: String? = null; private var requester = false
    private var tx: Crypto.Chain? = null; private var rx: Crypto.Chain? = null
    private var seq = 0L
    private var incoming: Payload? = null
    @Volatile private var running = false
    private var rec: AudioRecord? = null; private var track: AudioTrack? = null
    private val RATE = 16000; private val FRAME = 640
    @Suppress("DEPRECATION")
    val version: Int = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode

    fun start(name: String) {
        client.stopAdvertising(); client.stopDiscovery(); found.clear(); ui.peers(emptyList())
        myName = name; kp = Crypto.newKeyPair(); requester = false; seq = 0
        val s = Strategy.P2P_POINT_TO_POINT
        client.startAdvertising(name, SERVICE, connCb, AdvertisingOptions.Builder().setStrategy(s).build())
            .addOnFailureListener { ui.status("خطأ بالإعلان: ${it.message}") }
        client.startDiscovery(SERVICE, discCb, DiscoveryOptions.Builder().setStrategy(s).build())
            .addOnSuccessListener { ui.status("ادور على هواتف قريبة...") }
            .addOnFailureListener { ui.status("خطأ بالبحث: ${it.message}") }
    }
    fun call(i: Int) {
        requester = true
        client.requestConnection(myName, found.keys.elementAt(i), connCb)
            .addOnFailureListener { ui.status("خطأ بالاتصال: ${it.message}") }
    }
    fun hangUp() {
        running = false; rec?.stop(); rec?.release(); track?.stop(); track?.release()
        client.stopAllEndpoints(); ui.status("انتهت المكالمة")
    }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) { found[id] = i.endpointName; ui.peers(found.values.toList()) }
        override fun onEndpointLost(id: String) { found.remove(id); ui.peers(found.values.toList()) }
    }
    private val connCb = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, i: ConnectionInfo) { peer = id; client.acceptConnection(id, payCb) }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            if (r.status.isSuccess) {
                client.stopAdvertising(); client.stopDiscovery()
                client.sendPayload(id, Payload.fromBytes(byteArrayOf(1) + kp.public.encoded))
                client.sendPayload(id, Payload.fromBytes(byteArrayOf(3) + ByteBuffer.allocate(4).putInt(version).array()))
                ui.status("اتصلنا، اسوي التشفير...")
            } else ui.status("فشل الاتصال")
        }
        override fun onDisconnected(id: String) { if (running) hangUp() }
    }
    private val payCb = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            if (p.type == Payload.Type.FILE) { incoming = p; ui.status("استلم التحديث..."); return }
            val b = p.asBytes() ?: return
            when (b[0].toInt()) {
                1 -> onKey(b.copyOfRange(1, b.size))
                2 -> onAudio(b)
                3 -> if (version > ByteBuffer.wrap(b, 1, 4).int) client.sendPayload(id, Payload.fromBytes(byteArrayOf(4)))
                4 -> ui.askUpdate { client.sendPayload(id, Payload.fromBytes(byteArrayOf(5))) }
                5 -> try {
                    client.sendPayload(id, Payload.fromFile(File(ctx.applicationInfo.sourceDir))); ui.status("ارسل التحديث...")
                } catch (e: Exception) { ui.status("فشل ارسال التحديث") }
            }
        }
        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) {
            val p = incoming ?: return
            if (u.payloadId == p.id && u.status == PayloadTransferUpdate.Status.SUCCESS) {
                incoming = null
                Thread {
                    try {
                        val pf = p.asFile()!!; val uri = pf.asUri()
                        val ins = if (uri != null) ctx.contentResolver.openInputStream(uri) else pf.asJavaFile()?.inputStream()
                        val f = File(ctx.cacheDir, "update.apk")
                        ins!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                        ui.install(f)
                    } catch (e: Exception) { ui.status("فشل التحديث: ${e.message}") }
                }.start()
            }
        }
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
