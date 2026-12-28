package com.cleantv.signage
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.*
import java.net.*
import kotlin.concurrent.thread

class LocalUploadServer(
    private val context: Context,
    private val port: Int = 8080,
    private val onPlaylistChanged: () -> Unit
) {
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun adsDir(): File {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun start() {
        if (running) return
        running = true
        thread(isDaemon = true) {
            try {
                serverSocket = ServerSocket(port)
                while (running) {
                    val client = try { serverSocket?.accept() ?: break } catch (_: Exception) { break }
                    thread(isDaemon = true) { handleClient(client) }
                }
            } catch (_: Exception) {}
        }
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    fun getLocalIpAddress(): String = try {
        NetworkInterface.getNetworkInterfaces()?.toList()
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
            ?.hostAddress ?: "TV-IP"
    } catch (_: Exception) { "TV-IP" }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 120_000
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())
            val req = readLineAscii(input) ?: return
            val parts = req.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val rawTarget = parts[1]
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val c = line.indexOf(':')
                if (c > 0) headers[line.substring(0, c).trim().lowercase()] = line.substring(c + 1).trim()
            }
            val path = rawTarget.substringBefore('?')
            val query = if (rawTarget.contains('?')) rawTarget.substringAfter('?') else ""
            val params = if (query.isBlank()) emptyMap() else query.split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()

            when {
                method == "GET" && path == "/" -> send(output, 200, "OK", "text/html", buildPage())
                method == "POST" && path == "/upload" -> {
                    val safe = sanitize(params["name"].orEmpty().ifBlank { "ad_${System.currentTimeMillis()}.mp4" })
                    if (!safe.lowercase().endsWith(".mp4")) { send(output, 400, "Bad Request", "text/plain", "Only .mp4"); return }
                    val len = headers["content-length"]?.toLongOrNull() ?: 0L
                    if (len <= 0L) { send(output, 400, "Bad Request", "text/plain", "Empty"); return }
                    val buf = ByteArray(16 * 1024); var rem = len
                    FileOutputStream(File(adsDir(), safe)).use { fos ->
                        while (rem > 0) {
                            val r = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                            if (r == -1) break
                            fos.write(buf, 0, r); rem -= r
                        }
                    }
                    mainHandler.post(onPlaylistChanged)
                    send(output, 200, "OK", "text/plain", "Uploaded: $safe")
                }
                method == "POST" && path == "/delete" -> {
                    val f = File(adsDir(), sanitize(params["name"].orEmpty()))
                    if (f.exists() && f.isFile) { f.delete(); mainHandler.post(onPlaylistChanged) }
                    send(output, 200, "OK", "text/plain", "Deleted")
                }
                else -> send(output, 404, "Not Found", "text/plain", "Not found")
            }
        }
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
        }
    }

    private fun sanitize(name: String) = File(name).name.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun buildPage(): String {
        val files = adsDir().listFiles { f -> f.isFile && f.extension.equals("mp4", true) }?.sortedBy { it.name.lowercase() }.orEmpty()
        val list = if (files.isEmpty()) "<p style='color:#9ca3af'>No videos yet.</p>" else files.joinToString("") { f ->
            val mb = String.format("%.1f MB", f.length() / 1048576.0)
            val enc = URLEncoder.encode(f.name, "UTF-8")
            "<div class='row'><span><b>${f.name}</b> <small>($mb)</small></span><button class='del' onclick=\"del('$enc')\">Delete</button></div>"
        }
        return "<!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>TV Ad Upload</title><style>body{font-family:system-ui;background:#0f172a;color:#f8fafc;padding:20px}.card{max-width:480px;margin:auto;background:#1e293b;border-radius:16px;padding:20px}input{width:100%;margin:12px 0}button{background:#22c55e;color:#052e16;border:0;border-radius:10px;padding:12px;font-weight:700;width:100%}.row{display:flex;justify-content:space-between;align-items:center;padding:10px 0;border-bottom:1px solid #334155}.del{background:#ef4444;color:#fff;width:auto;padding:6px 12px}#s{margin-top:10px;color:#38bdf8}</style></head><body><div class='card'><h2>TV Ad Upload (.mp4)</h2><input id='f' type='file' accept='video/mp4,.mp4'><button onclick='up()'>Upload</button><div id='s'></div><h3>Current Videos</h3>$list</div><script>async function up(){const i=document.getElementById('f'),s=document.getElementById('s');if(!i.files.length)return;s.textContent='Uploading...';const r=await fetch('/upload?name='+encodeURIComponent(i.files[0].name),{method:'POST',body:i.files[0]});s.textContent=r.ok?'Uploaded!':'Failed';if(r.ok)setTimeout(()=>location.reload(),700)}async function del(n){if(confirm('Delete?')){await fetch('/delete?name='+n,{method:'POST'});location.reload()}}</script></body></html>"
    }

    private fun send(out: BufferedOutputStream, code: Int, msg: String, type: String, body: String) {
        val b = body.toByteArray(Charsets.UTF_8)
        out.write("HTTP/1.1 $code $msg\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(b); out.flush()
    }
}
