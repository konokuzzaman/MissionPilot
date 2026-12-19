package com.missionpilot.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.opencv.android.OpenCVLoader

class MainActivity : ComponentActivity() {

    private val vm: RoverViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!OpenCVLoader.initLocal()) {
            Toast.makeText(this, "OpenCV failed to load. Autonomous mode will not work.", Toast.LENGTH_LONG).show()
        }
        setContent {
            MaterialTheme(colorScheme = AppColors) {
                App(vm)
            }
        }
    }
}

private data class Tab(val icon: String, val label: String)

private val TABS = listOf(
    Tab("🎮", "Drive"),
    Tab("📷", "Camera"),
    Tab("🤖", "Auto"),
    Tab("🚧", "Avoid"),
    Tab("📟", "Sensors"),
    Tab("📊", "Reports"),
    Tab("🛠", "Tools")
)

@Composable
fun App(vm: RoverViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    var openReport by remember { mutableStateOf<String?>(null) }
    var showConnect by remember { mutableStateOf(false) }

    // Changing tabs stops a running mission and avoid mode. Drive, Avoid and Sensors do not need the camera.
    LaunchedEffect(tab) {
        if (tab != 2) vm.stopMission()
        vm.stopAvoid()          // any tab change ends obstacle avoid mode
        if (tab == 0 || tab == 3 || tab == 4) vm.stopCamera()
        vm.drive(0, 0)
    }

    Scaffold(
        containerColor = Pal.Bg,
        topBar = { TopStatusBar(vm) { showConnect = true } },
        bottomBar = {
            NavigationBar(containerColor = Pal.Surface) {
                TABS.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Text(t.icon, fontSize = 20.sp) },
                        label = { Text(t.label, fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedTextColor = Pal.Accent,
                            unselectedTextColor = Pal.Muted,
                            indicatorColor = Pal.Surface2
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                0 -> DriveScreen(vm) { showConnect = true }
                1 -> CameraScreen(vm) { showConnect = true }
                2 -> AutoScreen(vm, { showConnect = true }) { id -> openReport = id; tab = 5 }
                3 -> AvoidScreen(vm) { showConnect = true }
                4 -> SensorsScreen(vm) { showConnect = true }
                5 -> ReportsScreen(vm, openReport) { openReport = it }
                else -> ToolsScreen(vm) { showConnect = true }
            }
        }
    }

    if (showConnect) ConnectDialog(vm) { showConnect = false }
}

@Composable
fun TopStatusBar(vm: RoverViewModel, onBluetooth: () -> Unit) {
    val status by vm.link.status.collectAsStateWithLifecycle()
    val t by vm.link.telemetry.collectAsStateWithLifecycle()
    val streaming by vm.camera.streaming.collectAsStateWithLifecycle()
    val now = rememberNow()
    val fresh = t.receivedAtMs > 0 && now - t.receivedAtMs < 1000
    val connected = status == BluetoothLink.Status.CONNECTED

    Column(
        Modifier
            .fillMaxWidth()
            .background(Pal.Surface)
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text("Mission Pilot", color = Pal.Text, fontWeight = FontWeight.Black, fontSize = 20.sp)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusChip(
                when (status) {
                    BluetoothLink.Status.CONNECTED -> "BT connected"
                    BluetoothLink.Status.CONNECTING -> "BT connecting"
                    else -> "BT off - tap"
                },
                when (status) {
                    BluetoothLink.Status.CONNECTED -> Pal.Good
                    BluetoothLink.Status.CONNECTING -> Pal.Warn
                    else -> Pal.Bad
                },
                onBluetooth
            )
            StatusChip(if (streaming) "Camera live" else "Camera off", if (streaming) Pal.Good else Pal.Muted)
            if (connected && fresh) {
                StatusChip("%.1f V  %d%%".format(t.batteryV, batteryPercent(t.batteryV)),
                    if (t.batteryV < 10.5f) Pal.Bad else Pal.Good)
                StatusChip(
                    when (t.state) { 0 -> "Ready"; 1 -> "Safe stop"; else -> "Locked" },
                    stateColor(t.state)
                )
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun ConnectDialog(vm: RoverViewModel, onClose: () -> Unit) {
    val context = LocalContext.current

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    var permissionOk by remember { mutableStateOf(hasPermission()) }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    var enabled by remember { mutableStateOf(vm.bluetoothEnabled) }

    fun refresh() {
        enabled = vm.bluetoothEnabled
        devices = if (permissionOk && enabled) vm.pairedDevices() else emptyList()
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionOk = it; refresh()
    }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    LaunchedEffect(Unit) {
        if (!permissionOk && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else refresh()
    }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Pal.Surface,
        title = { Text("Connect to rover", color = Pal.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !vm.bluetoothAvailable -> Text("This phone has no Bluetooth.", color = Pal.Bad)
                    !permissionOk -> {
                        Text("Allow the Nearby devices permission to use Bluetooth.", color = Pal.Muted)
                        PillButton("Allow permission", Pal.Accent, Modifier.fillMaxWidth()) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                                permLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                    }
                    !enabled -> PillButton("Turn on Bluetooth", Pal.Accent, Modifier.fillMaxWidth()) {
                        enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                    devices.isEmpty() -> Text(
                        "No paired devices. Pair HC-05 first in phone Settings > Bluetooth (PIN 1234).",
                        color = Pal.Muted
                    )
                    else -> {
                        Text("Paired devices:", color = Pal.Muted, fontSize = 13.sp)
                        devices.forEach { d ->
                            val name = d.name ?: "Unknown"
                            val isHc = name.contains("HC", ignoreCase = true) || d.address == vm.lastDeviceAddress
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isHc) Pal.Accent.copy(alpha = 0.15f) else Pal.Surface2)
                                    .clickable { vm.connect(d); onClose() }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, color = Pal.Text, fontWeight = FontWeight.Bold)
                                    Text(d.address, color = Pal.Muted, fontSize = 11.sp)
                                }
                                if (isHc) Text("Rover?", color = Pal.Accent, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Pal.Accent) } }
    )
}
