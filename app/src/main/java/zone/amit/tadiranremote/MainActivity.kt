package zone.amit.tadiranremote

import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView

class MainActivity : ComponentActivity() {
    private val vm: RemoteViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        vm.checkTimer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var lab by rememberSaveable { mutableStateOf(false) }
            SentHaptics(vm.sentCount, vm.missed)
            AppTheme {
                if (lab) LabScreen(vm, onBack = { lab = false })
                else RemoteScreen(vm, onOpenLab = { lab = true })
            }
        }
    }
}

/** Vibrates when [sentCount] goes up, but not when the screen is merely rebuilt, and differently for [missed]. */
@Composable
private fun SentHaptics(sentCount: Int, missed: String?) {
    val view = LocalView.current
    var seen by remember { mutableIntStateOf(sentCount) }
    LaunchedEffect(sentCount) {
        if (sentCount > seen) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
                else HapticFeedbackConstants.KEYBOARD_TAP
            )
        }
        seen = sentCount
    }
    LaunchedEffect(missed) {
        if (missed != null) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT
                else HapticFeedbackConstants.LONG_PRESS
            )
        }
    }
}
