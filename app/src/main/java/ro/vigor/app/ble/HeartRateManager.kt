package ro.vigor.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import ro.vigor.app.Obs
import ro.vigor.app.data.Metrics
import java.util.concurrent.Executors
import ro.vigor.app.data.Repository
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

enum class ConnState { IDLE, SCANNING, CONNECTING, CONNECTED, RECONNECTING }

data class FoundDevice(val name: String, val address: String, val rssi: Int, val hasHrService: Boolean)

data class LiveData(
    val bpm: Int = 0,
    val ts: Long = 0,
    val rmssd60s: Double = 0.0,
    val hasRr: Boolean = false,
    val battery: Int? = null,
)

@SuppressLint("MissingPermission")
class HeartRateManager(private val ctx: Context, private val repo: Repository) {

    companion object {
        private val RECONNECT_TOKEN = Any()
        private val BUZZ_TOKEN = Any()
        val HR_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** Cât tace brățara până refacem legătura: 3 minute, apoi tot mai rar (cel mult 15), ca să nu consume bateria. */
        fun silenceLimitMs(relinks: Int): Long = (3L * (relinks + 1)).coerceAtMost(15L) * 60_000L

        /** Cât poate lipsi pulsul cât timp brățara răspunde: 5 minute, apoi tot mai rar (cel mult 30). */
        fun pulseLimitMs(relinks: Int): Long = (5L * (relinks + 1)).coerceAtMost(30L) * 60_000L

        /** Decodează caracteristica standard Heart Rate Measurement (0x2A37). */
        fun parseHr(v: ByteArray): Pair<Int, List<Int>>? {
            if (v.isEmpty()) return null
            val flags = v[0].toInt() and 0xFF
            var i = 1
            val bpm: Int
            if (flags and 0x01 != 0) {
                if (v.size < 3) return null
                bpm = (v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8); i = 3
            } else {
                if (v.size < 2) return null
                bpm = v[1].toInt() and 0xFF; i = 2
            }
            if (flags and 0x08 != 0) i += 2 // energy expended
            val rr = ArrayList<Int>()
            if (flags and 0x10 != 0) {
                while (i + 1 < v.size) {
                    val raw = (v[i].toInt() and 0xFF) or ((v[i + 1].toInt() and 0xFF) shl 8)
                    rr.add((raw * 1000L / 1024L).toInt()); i += 2
                }
            }
            return bpm to rr
        }
    }

    val state = Obs(ConnState.IDLE)
    val devices = Obs<List<FoundDevice>>(emptyList())
    val live = Obs(LiveData())
    val deviceName = Obs(repo.prefs.lastDeviceName)
    val simulating = Obs(false)
    /** ultimele ~10 minute de puls pentru graficul live */
    val recent = Obs<List<Pair<Long, Int>>>(emptyList())
    private val recentRr = ArrayDeque<Pair<Long, Int>>()

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val btManager = ctx.getSystemService(BluetoothManager::class.java)
    private var gatt: BluetoothGatt? = null
    private var userDisconnect = false
    private var closedForUpdate = false
    private var simThread: Thread? = null

    fun bluetoothOn(): Boolean = btManager?.adapter?.isEnabled == true

    // ---------- scanare ----------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            val uuids = result.scanRecord?.serviceUuids ?: emptyList()
            val hasHr = uuids.contains(ParcelUuid(HR_SERVICE)) || uuids.contains(ParcelUuid(WhoopProtocol.W4_SERVICE)) ||
                uuids.contains(ParcelUuid(WhoopProtocol.W5_SERVICE)) || name.contains("WHOOP", ignoreCase = true)
            val d = FoundDevice(name, result.device.address, result.rssi, hasHr)
            val list = devices.value.filter { it.address != d.address } + d
            devices.value = list.sortedWith(compareByDescending<FoundDevice> { it.hasHrService }.thenByDescending { it.rssi })
        }
    }

    fun startScan() {
        val scanner = btManager?.adapter?.bluetoothLeScanner ?: return
        devices.value = emptyList()
        state.value = ConnState.SCANNING
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
        } catch (e: SecurityException) { state.value = ConnState.IDLE; return }
        main.postDelayed({ stopScan() }, 20_000)
    }

    fun stopScan() {
        try { btManager?.adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
        if (state.value == ConnState.SCANNING) state.value = ConnState.IDLE
    }

    /** Brățările deja asociate în setările telefonului */
    fun bondedDevices(): List<FoundDevice> = try {
        btManager?.adapter?.bondedDevices?.filter { it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            ?.map { FoundDevice(it.name ?: it.address, it.address, 0, false) } ?: emptyList()
    } catch (_: SecurityException) { emptyList() }

    // ---------- conectare ----------
    fun connect(address: String, name: String?) {
        stopScan(); stopSimulation()
        val adapter = btManager?.adapter ?: return
        userDisconnect = false
        repo.prefs.lastDeviceAddress = address
        repo.prefs.lastDeviceName = name ?: address
        deviceName.value = name ?: address
        state.value = ConnState.CONNECTING
        attempts = 0
        log("conectare la ${name ?: address}")
        startService()
        val dev = adapter.getRemoteDevice(address)
        val bond = try { dev.bondState } catch (_: SecurityException) { BluetoothDevice.BOND_NONE }
        log("asociată în telefon: ${if (bond == BluetoothDevice.BOND_BONDED) "da" else "nu"}")
        if (bond == BluetoothDevice.BOND_NONE && (name ?: "").contains("WHOOP", true)) {
            // ca atunci când ai asociat-o din setările Android: întâi asocierea (Android afișează cererea), apoi conexiunea
            log("asociez brățara (acceptă cererea de asociere)")
            val gen = generation
            val rcv = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                    if (d.address != address) return
                    val st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                    if (st == BluetoothDevice.BOND_BONDED || st == BluetoothDevice.BOND_NONE) {
                        log(if (st == BluetoothDevice.BOND_BONDED) "asociere reușită" else "asocierea nu a reușit, încerc oricum conexiunea")
                        try { ctx.unregisterReceiver(this) } catch (_: Exception) {}
                        if (!userDisconnect && gen == generation) openGatt(address, autoConnect = false)
                    }
                }
            }
            ctx.registerReceiver(rcv, android.content.IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
            val started = try { dev.createBond() } catch (_: SecurityException) { false }
            if (!started) { try { ctx.unregisterReceiver(rcv) } catch (_: Exception) {}; openGatt(address, autoConnect = false) }
            return
        }
        // dacă telefonul o ține deja conectată (rămâne conectată în Bluetooth), brățara nu mai emite semnal,
        // deci autoConnect ar aștepta degeaba: ne atașăm direct la conexiunea existentă
        systemConnected(address, name)?.let { d ->
            log("brățara e deja conectată la telefon, mă atașez direct")
            openGatt(d.address, autoConnect = false, dev = d)
            return
        }
        // brățara deja asociată folosește adrese private care se schimbă: autoConnect lasă Android să o recunoască
        openGatt(address, autoConnect = bond == BluetoothDevice.BOND_BONDED)
    }

    /** Brățara, dacă Android o ține deja conectată (după adresă sau nume). */
    private fun systemConnected(address: String, name: String?): BluetoothDevice? = try {
        val list = btManager?.getConnectedDevices(BluetoothProfile.GATT) ?: emptyList()
        log("conectate la telefon: " + (if (list.isEmpty()) "niciuna" else list.joinToString { (it.name ?: "?") + " " + it.address }))
        list.firstOrNull { it.address == address } ?: list.firstOrNull { n -> name != null && (n.name ?: "").equals(name, true) }
    } catch (_: SecurityException) { null }

    private fun isBonded(address: String): Boolean = try {
        btManager?.adapter?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) { false }

    private var generation = 0
    /** Conexiunea deja anunțată, respectiv deja pregătită (servicii, abonări). */
    @Volatile private var connectedFor: BluetoothGatt? = null
    private var setupFor: BluetoothGatt? = null
    private var attempts = 0
    private var fail133 = 0
    private var lastRebond = 0L

    private fun rebond(address: String) {
        if (System.currentTimeMillis() - lastRebond < 3 * 60_000) {
            log("brățara tot refuză; bate de 2 ori pe ea până clipește ALBASTRU și apasă Conectează")
            openGatt(address, autoConnect = true); return
        }
        lastRebond = System.currentTimeMillis()
        stopHunt()
        gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
        gatt = null
        log("brățara refuză cheia veche, refac asocierea. Bate de 2 ori pe brățară până clipește ALBASTRU, apoi acceptă notificarea de asociere")
        val dev = btManager?.adapter?.getRemoteDevice(address) ?: return
        val removed = try { dev.javaClass.getMethod("removeBond").invoke(dev) as Boolean } catch (_: Exception) { false }
        log(if (removed) "asocierea veche ștearsă" else "nu am putut șterge asocierea veche (șterge-o din Bluetooth)")
        main.postDelayed({ if (!userDisconnect) connect(address, repo.prefs.lastDeviceName) }, 2500)
    }

    /** Închide orice conexiune veche (o brățară acceptă un singur client) și deschide una nouă. */
    private fun openGatt(address: String, autoConnect: Boolean, dev: BluetoothDevice? = null) {
        generation++
        main.removeCallbacks(watchdog)
        main.removeCallbacksAndMessages(RECONNECT_TOKEN)
        gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
        gatt = null
        ops.clear(); opBusy = false
        val device = dev ?: btManager?.adapter?.getRemoteDevice(address) ?: return
        gatt = try { device.connectGatt(ctx, autoConnect, gattCb, BluetoothDevice.TRANSPORT_LE) } catch (e: SecurityException) { log("lipsă permisiune Bluetooth"); null }
        if (gatt == null) { state.value = ConnState.IDLE; return }
        log(if (autoConnect) "aștept brățara (conectare automată)" else "conectare directă")
        main.postDelayed(watchdog, if (autoConnect) 120_000 else 25_000)
        if (autoConnect) startHunt(address)
    }

    // ---------- căutare activă a brățării asociate ----------
    // autoConnect singur poate aștepta la nesfârșit; scanăm în paralel și, când o vedem, ne conectăm direct.
    private var huntTarget: String? = null
    private var huntSeen = false
    private var lastHuntStart = 0L
    private val huntCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val target = huntTarget ?: return
            val name = result.scanRecord?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null }
            val savedName = repo.prefs.lastDeviceName
            val match = result.device.address == target ||
                (name != null && savedName != null && name.equals(savedName, true))
            if (!match) return
            stopHunt()
            huntSeen = true
            log("brățara văzută (${result.device.address}, semnal ${result.rssi} dBm), mă conectez direct")
            if (state.value == ConnState.CONNECTED || userDisconnect) return
            gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
            gatt = null
            val d = result.device
            main.postDelayed({ if (!userDisconnect && state.value != ConnState.CONNECTED) openGatt(d.address, autoConnect = false, dev = d) }, 800)
        }
        override fun onScanFailed(errorCode: Int) { log("scanare eșuată (cod $errorCode)") }
    }

    private fun startHunt(address: String) {
        if (huntTarget != null) return
        // Android blochează în tăcere aplicația dacă pornește scanarea de peste 5 ori în 30 s
        val now = System.currentTimeMillis()
        if (now - lastHuntStart < 8_000) {
            main.postDelayed({ if (!userDisconnect && state.value != ConnState.CONNECTED && gatt != null) startHunt(address) }, 8_000 - (now - lastHuntStart))
            return
        }
        lastHuntStart = now
        val scanner = btManager?.adapter?.bluetoothLeScanner ?: return
        huntTarget = address; huntSeen = false
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), huntCb)
            log("caut brățara prin scanare…")
        } catch (e: Exception) { huntTarget = null; return }
        main.postDelayed(huntTimeout, 90_000)
    }

    private val huntTimeout = Runnable {
        if (huntTarget != null && !huntSeen) log("nu am văzut brățara în 90 s; atinge-o de 2 ori ca s-o trezești")
        stopHunt()
    }

    private fun stopHunt() {
        main.removeCallbacks(huntTimeout)
        if (huntTarget == null) return
        huntTarget = null
        try { btManager?.adapter?.bluetoothLeScanner?.stopScan(huntCb) } catch (_: Exception) {}
    }

    /** Dacă rămâne blocat la „Se conectează”, reîncearcă de la zero (și golește cache-ul de servicii). */
    private val watchdog = Runnable {
        if (userDisconnect || state.value == ConnState.CONNECTED) return@Runnable
        val addr = repo.prefs.lastDeviceAddress ?: return@Runnable
        attempts++
        log("conectarea durează prea mult, reîncerc (#$attempts)")
        gatt?.let { refreshCache(it) }
        state.value = ConnState.RECONNECTING
        val sys = systemConnected(addr, repo.prefs.lastDeviceName)
        if (sys != null) openGatt(sys.address, autoConnect = false, dev = sys)
        else openGatt(addr, autoConnect = isBonded(addr) || attempts % 3 == 0)
    }

    private fun refreshCache(g: BluetoothGatt) {
        try { g.javaClass.getMethod("refresh").invoke(g) } catch (_: Exception) {}
    }

    fun reconnectLast() {
        val a = repo.prefs.lastDeviceAddress ?: return
        if (state.value == ConnState.IDLE && bluetoothOn()) { closedForUpdate = false; connect(a, repo.prefs.lastDeviceName) }
    }

    /** Reconectare pornită de aplicație, nu de om: nu trece peste o deconectare cerută de el. */
    fun autoReconnect() { if (!userDisconnect || closedForUpdate) reconnectLast() }

    /** Bluetooth oprit: închidem legătura moartă. Android nu anunță mereu deconectarea, iar starea ar rămâne „conectat”. */
    private fun onBluetoothOff() {
        if (simulating.value || state.value == ConnState.IDLE) return
        log("Bluetooth oprit pe telefon")
        stopHunt()
        generation++
        main.removeCallbacks(watchdog)
        main.removeCallbacks(keepAlive)
        main.removeCallbacksAndMessages(RECONNECT_TOKEN)
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        ops.clear(); opBusy = false; offloading = false
        state.value = ConnState.IDLE
    }

    private val btStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)) {
                android.bluetooth.BluetoothAdapter.STATE_OFF -> onBluetoothOff()
                android.bluetooth.BluetoothAdapter.STATE_ON -> main.postDelayed({ if (state.value == ConnState.IDLE) { log("Bluetooth pornit, reiau legătura"); autoReconnect() } }, 1500)
            }
        }
    }

    init { ctx.registerReceiver(btStateReceiver, android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)) }

    fun disconnect() {
        userDisconnect = true
        stopHunt()
        generation++
        main.removeCallbacks(watchdog)
        main.removeCallbacksAndMessages(RECONNECT_TOKEN)
        gatt?.disconnect(); gatt?.close(); gatt = null
        state.value = ConnState.IDLE
        stopSimulation()
        ctx.stopService(Intent(ctx, HrService::class.java))
    }

    /** Înainte de actualizare: oprește transmisia live și închide conexiunea, dar păstrează brățara aleasă. */
    fun closeForUpdate() {
        if (family != Family.GENERIC && state.value == ConnState.CONNECTED) {
            try { whoopCmd(WhoopProtocol.CMD_TOGGLE_REALTIME_HR, byteArrayOf(0)) } catch (_: Exception) {}
        }
        main.postDelayed({ if (!userDisconnect) { disconnect(); closedForUpdate = true } }, 800)
    }

    /** Actualizarea n-a mers sau a fost anulată: refacem legătura pe care am închis-o pentru ea. */
    fun resumeAfterUpdate() { main.postDelayed({ if (closedForUpdate) reconnectLast() }, 1500) }

    fun forget() {
        val addr = repo.prefs.lastDeviceAddress
        disconnect()
        // ștergem și asocierea din Android, ca următoarea asociere să pornească curat
        if (addr != null) try {
            val dev = btManager?.adapter?.getRemoteDevice(addr)
            if (dev != null && dev.bondState == BluetoothDevice.BOND_BONDED) dev.javaClass.getMethod("removeBond").invoke(dev)
        } catch (_: Exception) {}
        repo.prefs.lastDeviceAddress = null; repo.prefs.lastDeviceName = null; deviceName.value = null
    }

    private fun startService() {
        try { ctx.startForegroundService(Intent(ctx, HrService::class.java)) } catch (_: Exception) {}
    }

    // ---------- coadă de operații GATT (Android permite o singură operație în curs) ----------
    private val ops = ArrayDeque<(BluetoothGatt) -> Boolean>()
    private var opBusy = false
    private val opTimeout = Runnable { opBusy = false; nextOp() }

    private fun enqueue(op: (BluetoothGatt) -> Boolean) { main.post { ops.addLast(op); if (!opBusy) nextOp() } }

    private fun nextOp() {
        main.removeCallbacks(opTimeout)
        val g = gatt ?: run { ops.clear(); opBusy = false; return }
        while (ops.isNotEmpty()) {
            val op = ops.removeFirst()
            val started = try { op(g) } catch (_: Exception) { false }
            if (started) { opBusy = true; main.postDelayed(opTimeout, 4000); return }
        }
        opBusy = false
    }

    private fun opDone() { main.post { opBusy = false; nextOp() } }

    private fun subscribe(service: UUID, ch: UUID) = enqueue { g ->
        val c = g.getService(service)?.getCharacteristic(ch) ?: return@enqueue false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return@enqueue false
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(d)
        }
    }

    private fun write(service: UUID, ch: UUID, bytes: ByteArray) = enqueue { g ->
        val c = g.getService(service)?.getCharacteristic(ch) ?: return@enqueue false
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            c.value = bytes
            @Suppress("DEPRECATION")
            g.writeCharacteristic(c)
        }
    }

    private fun read(service: UUID, ch: UUID) = enqueue { g ->
        val c = g.getService(service)?.getCharacteristic(ch) ?: return@enqueue false
        g.readCharacteristic(c)
    }

    // ---------- WHOOP ----------
    @Volatile private var family = Family.GENERIC
    private var seq = 0
    private var reassemblers = HashMap<UUID, WhoopProtocol.Reassembler>()
    @Volatile private var lastStdHr = 0L
    @Volatile private var lastAnyHr = 0L
    /** Momentul ultimului puls live salvat, inclusiv dinainte de repornirea aplicației (0 = niciunul). */
    @Volatile var lastPulseTs = 0L
        private set
    init { io.execute { val t = repo.db.lastHrTs() ?: 0L; if (t > lastPulseTs) lastPulseTs = t } }
    val familyName = Obs<String?>(null)
    /** Jurnal scurt pentru diagnostic (servicii găsite, comenzi trimise, primul puls). */
    private val diagFile = java.io.File(ctx.filesDir, "diag.log")
    val diag = Obs<List<String>>(try { diagFile.readLines().takeLast(500) } catch (_: Exception) { emptyList() })
    fun log(msg: String) {
        val t = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val lines = (diag.value + "$t $msg").takeLast(500)
        diag.value = lines
        try { diagFile.writeText(lines.joinToString("\n")) } catch (_: Exception) {}
    }

    private fun whoopCmd(cmd: Int, payload: ByteArray) {
        seq = (seq + 1) and 0xFF
        val bytes = WhoopProtocol.build(family, cmd, payload, seq)
        if (family == Family.WHOOP5) write(WhoopProtocol.W5_SERVICE, WhoopProtocol.W5_CMD, bytes)
        else write(WhoopProtocol.W4_SERVICE, WhoopProtocol.W4_CMD, bytes)
    }

    // ---------- vibrație și alarmă pe brățară (WHOOP 4) ----------
    val canBuzz: Boolean get() = family == Family.WHOOP4 && state.value == ConnState.CONNECTED

    /** Momentul ultimei vibrații cerute și dacă brățara a anunțat că a pornit-o / terminat-o. */
    @Volatile private var buzzSent = 0L
    private var buzzFired = false
    private var buzzDone = true

    /**
     * Vibrație scurtă, cu modelul ales în Setări: [modelul din brățară, repetări după prima].
     * Modelul 2 cu o repetare = 4 bâzâituri în ~2 s (simțit de Valentin, 3.44). Oprirea (122) cerută la 600 ms n-a scurtat-o.
     * NU trimite comanda 68 (RUN_ALARM): pornește alarma brățării, care vibrează fără oprire (2.01.2027, 3.43).
     */
    fun buzz(why: String = "", pattern: Pair<Int, Int> = repo.prefs.buzzPattern) {
        if (!canBuzz) return
        main.post {
            main.removeCallbacksAndMessages(BUZZ_TOKEN)
            play(pattern)
            log("${why.ifEmpty { "alarmă" }}: vibrație trimisă, model ${pattern.first}/${pattern.second}")
            // fără repetări brățara poate să nu facă nimic: atunci cerem una și ținem minte
            if (pattern.second == 0) later(1500) {
                if (!buzzFired) {
                    val p = pattern.first to 1
                    if (repo.prefs.buzzPattern == pattern) repo.prefs.buzzPattern = p
                    log("modelul ${pattern.first}/0 nu a pornit, încerc ${p.first}/1"); play(p)
                }
            }
            // nicio vibrație nu are voie să țină mai mult de atât
            later(5000) {
                if (buzzFired && !buzzDone) {
                    log("vibrația nu s-a terminat singură, o opresc")
                    whoopCmd(WhoopProtocol.CMD_STOP_HAPTICS, byteArrayOf(0)); whoopCmd(69, byteArrayOf(1)); play(2 to 1)
                }
            }
        }
    }

    private fun later(ms: Long, f: () -> Unit) { main.postAtTime(f, BUZZ_TOKEN, android.os.SystemClock.uptimeMillis() + ms) }

    private fun play(p: Pair<Int, Int>) {
        buzzFired = false; buzzDone = false; buzzSent = System.currentTimeMillis()
        if (canBuzz) whoopCmd(WhoopProtocol.CMD_HAPTICS, byteArrayOf(p.first.toByte(), p.second.toByte(), 0, 0, 0))
    }

    /** Oprește orice vibrație sau alarmă care merge acum pe brățară. */
    fun stopBuzz() {
        if (!canBuzz) return
        main.post {
            main.removeCallbacksAndMessages(BUZZ_TOKEN)
            whoopCmd(WhoopProtocol.CMD_STOP_HAPTICS, byteArrayOf(0))
            whoopCmd(69, byteArrayOf(1))
            log("vibrația brățării: oprire cerută")
        }
    }

    /** Programează alarma internă a brățării (sună chiar dacă telefonul nu e lângă ea). */
    fun setStrapAlarm(epochSec: Long) {
        if (!canBuzz) return
        val b = byteArrayOf(1, (epochSec and 0xFF).toByte(), ((epochSec shr 8) and 0xFF).toByte(), ((epochSec shr 16) and 0xFF).toByte(), ((epochSec shr 24) and 0xFF).toByte(), 0, 0, 0, 0)
        main.post { whoopCmd(66, b); log("alarmă programată în brățară: " + java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale("ro")).format(java.util.Date(epochSec * 1000))) }
    }

    fun clearStrapAlarm() {
        if (!canBuzz) return
        main.post { whoopCmd(69, byteArrayOf(1)); log("alarma din brățară oprită") }
    }

    /** Pornește transmisia de puls + RR în timp real. O repetăm periodic dacă brățara tace. */
    private fun armRealtime() {
        if (family == Family.GENERIC) return
        whoopCmd(WhoopProtocol.CMD_TOGGLE_REALTIME_HR, byteArrayOf(1))
    }

    private val keepAlive = object : Runnable {
        override fun run() {
            if (state.value == ConnState.CONNECTED && family != Family.GENERIC) {
                if (linkSilent()) { relinkSilent("brățara nu răspunde deși apare conectată"); return }
                if (pulseSilent()) { pulseRelinks++; relinkSilent("brățara răspunde, dar pulsul nu vine"); return }
                if (System.currentTimeMillis() - lastAnyHr > 30_000) armRealtime()
                if (offloading && System.currentTimeMillis() - lastHistoryFrame > 90_000 && onOffloadStall()) return
                if (!offloading && System.currentTimeMillis() - lastOffloadStart > 30 * 60_000) startOffload()
                whoopCmd(WhoopProtocol.CMD_GET_BATTERY, byteArrayOf(0))
            }
            main.postDelayed(this, 60_000)
        }
    }

    // ---------- legătură „conectată”, dar moartă ----------
    // Noaptea de 22/23.12: Android a ținut starea „conectat”, dar brățara n-a mai răspuns la nimic ore întregi.
    // Brățara răspunde la cererea de baterie din fiecare minut chiar și când nu e pe mână, deci tăcerea completă
    // înseamnă legătură moartă: o închidem și o deschidem din nou.
    /** Momentul ultimei notificări de orice fel (puls, baterie, istoric) sau al începutului legăturii. */
    @Volatile private var lastFrameAt = 0L
    private var silentRelinks = 0

    private fun linkSilent() = family == Family.WHOOP4 && lastFrameAt > 0 &&
        System.currentTimeMillis() - lastFrameAt > silenceLimitMs(silentRelinks)

    // Noaptea de 29/30.12: bateria răspundea la fiecare minut, dar pulsul și istoricul nu mai veneau deloc.
    /** Momentul ultimului mesaj de puls, chiar și cu valoarea 0, sau al începutului legăturii. */
    @Volatile private var lastPulseFrame = 0L
    @Volatile private var pulseRelinks = 0

    // și brățara scoasă de pe mână poate tăcea, deci încercările se răresc până la 30 de minute
    private fun pulseSilent() = family == Family.WHOOP4 && lastPulseFrame > 0 &&
        System.currentTimeMillis() - lastPulseFrame > pulseLimitMs(pulseRelinks)

    private fun onPulseFrame() { lastPulseFrame = System.currentTimeMillis(); pulseRelinks = 0 }

    /** Descărcarea a înghețat: o reluăm de unde a rămas; a treia oară la rând fără nicio dată nouă refacem legătura. */
    private fun onOffloadStall(): Boolean {
        offloading = false
        offloadStalls = if (histTotal > 0) 1 else offloadStalls + 1
        log("descărcarea s-a întrerupt după ${histTotal / 60} min de date (#$offloadStalls)")
        syncStatus.value = "Descărcarea s-a întrerupt, reîncerc mai târziu"
        if (histTotal > 0) imported.value = imported.value + 1   // ce s-a adus deja se vede imediat
        if (offloadStalls > 9) return false                      // rămâne încercarea obișnuită, la 30 de minute
        if (offloadStalls % 3 == 0) { relinkSilent("descărcarea nu primește nimic"); return true }
        startOffload()
        return false
    }

    private fun relinkSilent(why: String) {
        val addr = repo.prefs.lastDeviceAddress ?: return
        silentRelinks++
        log("$why, refac legătura (#$silentRelinks)")
        offloading = false
        syncStatus.value = null
        live.value = live.value.copy(battery = null)
        state.value = ConnState.RECONNECTING
        // întâi cerem deconectarea și îi lăsăm timp: cu close() imediat, Android poate ține legătura moartă și ne-am reatașa la ea
        try { gatt?.let { refreshCache(it); it.disconnect() } } catch (_: Exception) {}
        val gen = generation
        main.postDelayed({ if (!userDisconnect && gen == generation) openGatt(addr, autoConnect = isBonded(addr)) }, 2500)
    }

    private fun setupLink(g: BluetoothGatt) {
        ops.clear(); opBusy = false
        lastFrameAt = System.currentTimeMillis()
        lastPulseFrame = lastFrameAt
        reassemblers.clear()
        family = when {
            g.getService(WhoopProtocol.W5_SERVICE) != null -> Family.WHOOP5
            g.getService(WhoopProtocol.W4_SERVICE) != null -> Family.WHOOP4
            else -> Family.GENERIC
        }
        log("servicii: " + g.services.joinToString(", ") { sv ->
            val u = sv.uuid.toString(); if (u.endsWith("-0000-1000-8000-00805f9b34fb")) u.substring(4, 8) else u.substring(0, 8)
        })
        familyName.value = when (family) {
            Family.WHOOP4 -> "WHOOP (protocol 3.0/4.0)"; Family.WHOOP5 -> "WHOOP 5.0 / MG"; Family.GENERIC -> "Senzor puls standard"
        }
        val hasStd = g.getService(HR_SERVICE)?.getCharacteristic(HR_MEASUREMENT) != null
        log("familie: ${familyName.value}, profil puls standard: ${if (hasStd) "da" else "nu"}")
        if (family == Family.GENERIC && !hasStd) {
            log("nu am găsit niciun serviciu de puls")
            state.value = ConnState.IDLE
            g.disconnect()
            return
        }
        when (family) {
            Family.WHOOP4 -> {
                // o scriere confirmată deschide legătura criptată (bond), apoi ne abonăm la notificări
                whoopCmd(WhoopProtocol.CMD_GET_BATTERY, byteArrayOf(0))
                WhoopProtocol.W4_NOTIFY.forEach { subscribe(WhoopProtocol.W4_SERVICE, it) }
                if (hasStd) subscribe(HR_SERVICE, HR_MEASUREMENT)
                whoopCmd(WhoopProtocol.CMD_STOP_RAW_REALTIME, byteArrayOf(0))
                setClock()
                armRealtime()
                whoopCmd(WhoopProtocol.CMD_GET_BATTERY, byteArrayOf(0))
            }
            Family.WHOOP5 -> {
                write(WhoopProtocol.W5_SERVICE, WhoopProtocol.W5_CMD, WhoopProtocol.W5_HELLO)
                WhoopProtocol.W5_NOTIFY.forEach { subscribe(WhoopProtocol.W5_SERVICE, it) }
                if (hasStd) subscribe(HR_SERVICE, HR_MEASUREMENT)
                armRealtime()
                whoopCmd(WhoopProtocol.CMD_GET_BATTERY, byteArrayOf(0))
            }
            Family.GENERIC -> {
                subscribe(HR_SERVICE, HR_MEASUREMENT)
                read(BATTERY_SERVICE, BATTERY_LEVEL)
            }
        }
        enqueue { state.value = ConnState.CONNECTED; attempts = 0; fail133 = 0; main.removeCallbacks(watchdog); log("legătură gata"); false }
        if (family == Family.WHOOP4) {
            main.postDelayed({ stopBuzz() }, 1500)   // o vibrație rămasă pornită nu supraviețuiește reconectării
            main.postDelayed({ startOffload() }, 4000)
        }
        main.removeCallbacks(keepAlive)
        main.postDelayed(keepAlive, 20_000)
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) { try { g.close() } catch (_: Exception) {}; return }  // conexiune veche
            log("conexiune: ${if (newState == BluetoothProfile.STATE_CONNECTED) "conectat" else "deconectat"} (cod $status)")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // Android anunță uneori de două ori aceeași conexiune; pregătită de două ori, abonarea la puls se pierde
                if (connectedFor === g) return
                connectedFor = g
                main.post {
                    stopHunt()
                    // brățara a răspuns: termenul de conectare o ia de la capăt, altfel rupe o legătură abia făcută
                    if (g === gatt && state.value != ConnState.CONNECTED) { main.removeCallbacks(watchdog); main.postDelayed(watchdog, 25_000) }
                }
                state.value = ConnState.CONNECTING
                // golim cache-ul GATT al telefonului ca să citim mereu tabela reală a brățării
                refreshCache(g)
                main.postDelayed({ if (g === gatt) g.discoverServices() }, 800)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedFor = null
                main.removeCallbacks(keepAlive)
                main.post { ops.clear(); opBusy = false }
                if (userDisconnect) { g.close(); return }
                state.value = ConnState.RECONNECTING
                if (status == 133 || status == 8 || status == 62) refreshCache(g)
                val addr = g.device.address
                // brățara emite, dar refuză legătura de mai multe ori: și-a pierdut cheia de asociere.
                // Refacem automat asocierea (exact pașii care merg manual: ștergere din Bluetooth + asociere nouă).
                if (status == 133) fail133++ else fail133 = 0
                if (fail133 >= 2 && isBonded(addr)) {
                    fail133 = 0
                    main.post { rebond(addr) }
                    return
                }
                val gen = generation
                // reconectare automată: întâi direct, apoi cu autoConnect (așteaptă până brățara e în raza de acțiune)
                attempts++
                main.postAtTime({
                    if (!userDisconnect && gen == generation) openGatt(addr, autoConnect = isBonded(addr) || attempts > 2)
                }, RECONNECT_TOKEN, android.os.SystemClock.uptimeMillis() + 2000)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS || g.services.isEmpty()) {
                log("descoperirea serviciilor a eșuat (cod $status)")
                refreshCache(g); main.postDelayed({ if (g === gatt) g.discoverServices() }, 1000); return
            }
            main.post { if (g === gatt && setupFor !== g) { setupFor = g; setupLink(g) } }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("abonare ${d.characteristic.uuid.toString().substring(0, 8)} eșuată (cod $status)")
            opDone()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("scriere comandă eșuată (cod $status)")
            opDone()
        }

        @Deprecated("API < 33")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33 && ch.uuid == BATTERY_LEVEL && family == Family.GENERIC) ch.value?.firstOrNull()?.let { battery(it) }
            opDone()
        }

        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (ch.uuid == BATTERY_LEVEL && family == Family.GENERIC) value.firstOrNull()?.let { battery(it) }
            opDone()
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) ch.value?.let { onNotify(ch.uuid, it) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            onNotify(ch.uuid, value)
        }
    }

    private fun onNotify(uuid: UUID, value: ByteArray) {
        lastFrameAt = System.currentTimeMillis()
        silentRelinks = 0
        if (uuid == HR_MEASUREMENT) {
            lastStdHr = System.currentTimeMillis()
            onPulseFrame()
            onHr(value)
            return
        }
        if (family == Family.GENERIC) return
        val r = synchronized(reassemblers) { reassemblers.getOrPut(uuid) { WhoopProtocol.Reassembler(family) } }
        val frames = synchronized(r) { r.feed(value) }
        for (f in frames) {
            when (val p = WhoopProtocol.parse(family, f)) {
                is WhoopProtocol.Parsed.Realtime -> {
                    onPulseFrame()
                    // dacă vine deja puls pe profilul standard, nu dublăm datele
                    if (System.currentTimeMillis() - lastStdHr > 3000 && p.bpm in 25..230)
                        handleSample(System.currentTimeMillis(), p.bpm, p.rrMs)
                }
                is WhoopProtocol.Parsed.Battery -> live.value = live.value.copy(battery = p.percent)
                is WhoopProtocol.Parsed.Buzzed -> if (!offloading || System.currentTimeMillis() - buzzSent < 15_000) main.post {
                    if (p.on) buzzFired = true else buzzDone = true
                    log(if (p.on) "brățara confirmă: a vibrat" else "brățara confirmă: s-a oprit (${System.currentTimeMillis() - buzzSent} ms de la cerere)")
                }
                is WhoopProtocol.Parsed.History -> onHistory(p)
                is WhoopProtocol.Parsed.Meta -> onMeta(p)
                null -> {}
            }
        }
    }

    // ---------- descărcarea istoricului din memoria brățării (WHOOP 4.0) ----------
    /** Text de stare pentru sincronizare + momentul ultimei sincronizări reușite. */
    val syncStatus = Obs<String?>(null)
    val lastSync = Obs(repo.prefs.lastSync)
    /** Crește după fiecare import, ca ecranele să se reîncarce. */
    val imported = Obs(0)
    @Volatile private var offloading = false
    @Volatile private var lastHistoryFrame = 0L
    private var lastOffloadStart = 0L
    private val histBuf = ArrayList<Triple<Long, Int, List<Int>>>()
    private val tempBuf = ArrayList<Pair<Long, Int>>()
    private val envBuf = ArrayList<ro.vigor.app.data.EnvSample>()
    private val rawBuf = ArrayList<String>()
    private val spo2Buf = ArrayList<ro.vigor.app.data.Spo2Sample>()
    @Volatile private var histTotal = 0
    @Volatile private var offloadStalls = 0
    private var histSkippedVersion = -1

    fun startOffload() {
        if (family != Family.WHOOP4 || state.value != ConnState.CONNECTED && state.value != ConnState.CONNECTING) return
        if (offloading && System.currentTimeMillis() - lastHistoryFrame < 90_000) return
        offloading = true
        lastOffloadStart = System.currentTimeMillis()
        lastHistoryFrame = lastOffloadStart
        histTotal = 0
        synchronized(histBuf) { histBuf.clear(); tempBuf.clear(); envBuf.clear(); rawBuf.clear(); spo2Buf.clear() }
        syncStatus.value = "Descarc datele din brățară…"
        log("pornesc descărcarea istoricului (sincronizare rapidă)")
        // memoria biometrică (puls, RR, temperatură, mișcare) cere ceasul setat și modul de sincronizare rapidă
        whoopCmd(WhoopProtocol.CMD_HELLO_HARVARD, byteArrayOf(0))
        setClock()
        whoopCmd(WhoopProtocol.CMD_ENTER_HIGH_FREQ_SYNC, ByteArray(0))
        whoopCmd(WhoopProtocol.CMD_SEND_HISTORY, byteArrayOf(0))
    }

    /** Ceasul brățării: fără el (ex. luni fără aplicația WHOOP) brățara nu mai scrie datele biometrice în memorie. */
    private fun setClock() {
        val unix = System.currentTimeMillis() / 1000
        val p = ByteArray(9)
        for (i in 0 until 4) p[i] = ((unix shr (8 * i)) and 0xFF).toByte()
        whoopCmd(WhoopProtocol.CMD_SET_CLOCK, p)
    }

    private var emptyOffloads = 0
    /** Descărcarea a cerut-o omul: dacă e goală, nu înseamnă că brățara nu mai scrie (vezi [emptyOffloads]). */
    @Volatile private var asked = false
    private var lastComplete = 0L

    enum class Pull { NO_LINK, FRESH, RUNNING }
    /** Cere acum datele din memoria brățării (trasul în jos pe prima pagină). Gata = [imported] crește. */
    fun requestHistory(): Pull {
        if (family != Family.WHOOP4 || state.value != ConnState.CONNECTED || simulating.value) return Pull.NO_LINK
        if (System.currentTimeMillis() - lastComplete < 60_000) return Pull.FRESH
        if (!offloading) asked = true
        startOffload()
        return Pull.RUNNING
    }
    /** Descărcarea merge și a primit ceva în ultimele secunde. */
    fun historyFlowing() = offloading && System.currentTimeMillis() - lastHistoryFrame < 20_000

    private fun onHistory(p: WhoopProtocol.Parsed.History) {
        lastHistoryFrame = System.currentTimeMillis()
        if (p.grav != null && p.unix > 0) {
            val ts = p.unix * 1000
            val now = System.currentTimeMillis()
            if (ts in (now - 30L * 24 * 3600_000)..(now + 10 * 60_000))
                synchronized(histBuf) { envBuf.add(ro.vigor.app.data.EnvSample(ts, p.grav[0], p.grav[1], p.grav[2], p.contact ?: 0, p.light ?: 0)) }
        }
        if (p.hr == 0) {
            if (histSkippedVersion != p.version) { histSkippedVersion = p.version; log("format istoric necunoscut v${p.version}, îl sar") }
            return
        }
        val now = System.currentTimeMillis()
        val ts = p.unix * 1000
        if (ts < now - 30L * 24 * 3600_000 || ts > now + 10 * 60_000) return   // ceas al brățării neplauzibil
        synchronized(histBuf) {
            if (p.hr in 25..230) histBuf.add(Triple(ts, p.hr, p.rr))
            p.tempRaw?.let { if (it > 0) tempBuf.add(ts to it) }
            if (p.raw != null) {
                // octeții de la 72 încolo, pentru export: oxigenul e la 86, iar la 76 pare să fie temperatura pielii în °C
                val tail = p.raw.copyOfRange(72, p.raw.size)
                rawBuf.add("${p.unix}," + tail.joinToString("") { "%02x".format(it) })
                ro.vigor.app.data.Spo2.fromTail(tail)?.let { spo2Buf.add(ro.vigor.app.data.Spo2Sample(ts, it)) }
            }
        }
    }

    private fun onMeta(m: WhoopProtocol.Parsed.Meta) {
        lastHistoryFrame = System.currentTimeMillis()
        when (m.kind) {
            WhoopProtocol.META_START -> offloading = true
            WhoopProtocol.META_END -> {
                val recs: List<Triple<Long, Int, List<Int>>>
                val temps: List<Pair<Long, Int>>
                val envs: List<ro.vigor.app.data.EnvSample>
                val raws: List<String>
                val spo2: List<ro.vigor.app.data.Spo2Sample>
                synchronized(histBuf) { raws = ArrayList(rawBuf); rawBuf.clear(); spo2 = ArrayList(spo2Buf); spo2Buf.clear(); recs = ArrayList(histBuf); temps = ArrayList(tempBuf); envs = ArrayList(envBuf); histBuf.clear(); tempBuf.clear(); envBuf.clear() }
                val ack = m.ack
                // salvăm întâi local, abia apoi confirmăm brățării (ca să nu piardă date)
                io.execute {
                    val stamps = recs.map { it.first } + temps.map { it.first } + envs.map { it.ts } + spo2.map { it.ts }
                    // înainte, ca o închidere la mijloc să nu lase rezultate vechi pe disc; după, dacă s-a calculat ceva între timp
                    fun forget() { if (stamps.isNotEmpty()) repo.invalidateRange(stamps.min(), stamps.max()) }
                    val ok = try { forget(); repo.db.importHistory(recs, temps); repo.db.importEnv(envs); repo.db.importSpo2(spo2); RawLog.add(ctx, raws); forget(); true } catch (e: Exception) { log("eroare la salvare: ${e.message}"); false }
                    if (ok) {
                        histTotal += recs.size
                        syncStatus.value = "Descarc datele din brățară… ${histTotal / 60} min de date"
                        if (ack != null) main.post { whoopCmd(WhoopProtocol.CMD_HISTORY_ACK, byteArrayOf(1) + ack) }
                    }
                }
            }
            WhoopProtocol.META_COMPLETE -> {
                io.execute {
                    offloading = false
                    offloadStalls = 0
                    val now = System.currentTimeMillis()
                    repo.prefs.lastSync = now
                    lastSync.value = now
                    log("descărcare completă: ${histTotal} secunde de date")
                    main.post { whoopCmd(WhoopProtocol.CMD_EXIT_HIGH_FREQ_SYNC, ByteArray(0)) }
                    lastComplete = now
                    if (histTotal > 0) emptyOffloads = 0 else if (!asked) emptyOffloads++
                    asked = false
                    // după 2 descărcări goale cu ceasul setat: o singură repornire a brățării, ca să „prindă” ceasul
                    if (emptyOffloads >= 2 && !repo.prefs.strapClockReboot) {
                        repo.prefs.strapClockReboot = true
                        log("memoria e goală deși ceasul e setat: repornesc brățara o dată ca să-l preia")
                        main.postDelayed({ whoopCmd(WhoopProtocol.CMD_REBOOT, byteArrayOf(0)) }, 1500)
                    }
                    syncStatus.value = if (histTotal > 0) "Sincronizat: ${histTotal / 60} minute noi din brățară" else "Sincronizat, nimic nou"
                    imported.value = imported.value + 1
                }
            }
        }
    }

    private fun battery(b: Byte) { live.value = live.value.copy(battery = b.toInt() and 0xFF) }

    private fun onHr(value: ByteArray) {
        val (bpm, rr) = parseHr(value) ?: return
        if (bpm <= 0) return
        handleSample(System.currentTimeMillis(), bpm, rr)
    }

    @Synchronized
    private fun handleSample(now: Long, bpm: Int, rr: List<Int>) {
        if (lastAnyHr == 0L || now - lastAnyHr > 60_000) log("puls primit: $bpm bpm, RR: ${if (rr.isEmpty()) "nu" else "da"}")
        lastAnyHr = now
        lastPulseTs = now
        io.execute { repo.db.insertHr(now, bpm, rr) }
        for (r in rr) recentRr.addLast(now to r)
        while (recentRr.isNotEmpty() && recentRr.first().first < now - 60_000) recentRr.removeFirst()
        val rm = Metrics.rmssd(Metrics.cleanRr(recentRr.map { it.second }))
        live.value = live.value.copy(bpm = bpm, ts = now, rmssd60s = rm, hasRr = rr.isNotEmpty() || live.value.hasRr)
        recent.value = (recent.value + (now to bpm)).dropWhile { it.first < now - 10 * 60_000 }
    }

    // ---------- simulator (pentru test fără brățară) ----------
    fun startSimulation() {
        if (simThread != null) return
        simulating.value = true
        state.value = ConnState.CONNECTED
        deviceName.value = "Simulator"
        familyName.value = "Simulator"
        simThread = Thread {
            val rnd = Random(System.nanoTime())
            var t = 0.0
            try {
                while (!Thread.currentThread().isInterrupted) {
                    t += 1.0
                    val target = 68 + 10 * sin(t / 90.0) + rnd.nextDouble() * 3
                    val rrs = ArrayList<Int>()
                    var acc = 0
                    while (acc < 1000) {
                        val beat = (60000 / target + 40 * sin(2 * PI * (t + acc / 1000.0) / 4.5) + rnd.nextDouble() * 20 - 10).toInt()
                        rrs.add(beat); acc += beat
                    }
                    handleSample(System.currentTimeMillis(), target.toInt(), rrs)
                    Thread.sleep(1000)
                }
            } catch (_: InterruptedException) {}
        }.also { it.start() }
        startService()
    }

    fun stopSimulation() {
        simThread?.interrupt(); simThread = null
        if (simulating.value) {
            simulating.value = false
            state.value = ConnState.IDLE
            deviceName.value = repo.prefs.lastDeviceName
        }
    }
}
