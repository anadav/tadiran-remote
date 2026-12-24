package zone.amit.tadiranremote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The bytes the lab can edit, and which of their bits are already decoded (shown dimmer). */
private val KNOWN_BITS = listOf(0x00, 0x77, 0x7E, 0x00, 0xFF, 0xF0, 0xC3)

/**
 * Sends the current state with chosen bits flipped, to find what the undecoded bits do by
 * watching how the AC reacts.
 */
@Composable
fun LabScreen(vm: RemoteViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val base = TadiranProtocol.encode(vm.state)
    val masks = vm.probeMasks
    val probe = TadiranProtocol.withChecksum(
        ByteArray(TadiranProtocol.FRAME_BYTES) { (base[it].toInt() xor masks[it]).toByte() }
    )

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Lab", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                "Sends the remote's current state (${vm.state.describe()}) with the bits you tap flipped. " +
                    "Dim bits are already decoded. Turn the AC on in the main screen first, then flip bits, " +
                    "send, and watch the AC's panel. Similar remotes can also change service settings, " +
                    "so go one step at a time. \"Send normal\" goes back to the plain state.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )

            KNOWN_BITS.forEachIndexed { byte, known ->
                Text(
                    "Byte $byte",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (7 downTo 0).forEach { bit ->
                        BitToggle(
                            bit = bit,
                            value = probe[byte].toInt() shr bit and 1,
                            known = known shr bit and 1 == 1,
                            flipped = masks[byte] shr bit and 1 == 1,
                            onClick = { vm.probeMasks = masks.copyOf().also { it[byte] = it[byte] xor (1 shl bit) } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            FrameLine("Normal", base)
            FrameLine("Probe ", probe)

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.sendProbe(probe) }) { Text("Send probe") }
                OutlinedButton(onClick = vm::resend) { Text("Send normal") }
                TextButton(onClick = { vm.probeMasks = IntArray(TadiranProtocol.FRAME_BYTES) }) { Text("Clear") }
            }
            Text(
                vm.status,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            if (vm.probesSent.isNotEmpty()) {
                Text(
                    "Sent probes",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                vm.probesSent.forEach {
                    Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** One bit of the frame: its number and current value; highlighted when flipped, dim when [known]. */
@Composable
private fun BitToggle(
    bit: Int,
    value: Int,
    known: Boolean,
    flipped: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (flipped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = when {
            flipped -> MaterialTheme.colorScheme.onPrimary
            known -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
            else -> MaterialTheme.colorScheme.onSurface
        },
        modifier = modifier.height(48.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("b$bit", style = MaterialTheme.typography.labelSmall)
            Text("$value", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FrameLine(label: String, frame: ByteArray) {
    Row {
        Text(label, fontWeight = FontWeight.Medium, modifier = Modifier.width(64.dp))
        Text(TadiranProtocol.hex(frame), fontFamily = FontFamily.Monospace)
    }
}
