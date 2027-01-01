package dk.foss.jarvis.androidtools

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle

@Composable
fun AndroidToolsHost(activity: ComponentActivity, vm: AndroidToolsViewModel) {
    LaunchedEffect(activity, vm) {
        activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.runForeground(activity) }
    }
    vm.pending?.let { confirmation ->
        AlertDialog(
            onDismissRequest = { vm.answer(false) },
            title = { Text("Allow Android action?") },
            text = { Text(AndroidToolPolicy.description(confirmation.command)) },
            confirmButton = { TextButton(onClick = { vm.answer(true) }) { Text("Allow once") } },
            dismissButton = { TextButton(onClick = { vm.answer(false) }) { Text("Decline") } },
        )
    }
}

@Composable
fun AndroidToolsSection(activity: ComponentActivity, vm: AndroidToolsViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Android tools", modifier = Modifier.weight(1f).padding(top = 12.dp))
            Switch(checked = vm.enabled, onCheckedChange = vm::setToolsEnabled)
        }
        Text("While Hermes is open, share the launcher app list and allow requests for clock actions, app opening and media controls.")
        Text(vm.status, style = MaterialTheme.typography.bodySmall)
        vm.lastResult?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (vm.enabled) {
            ActionCategory.values().forEach { category ->
                Row(Modifier.fillMaxWidth()) {
                    Text(category.setting, modifier = Modifier.weight(1f).padding(top = 12.dp))
                    Switch(checked = category in vm.approvals, onCheckedChange = { vm.setApproval(category, it) })
                }
            }
            Text("Local tests (these do not contact Hermes)", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = vm::countApps) { Text("Count launchable apps") }
            TextButton(onClick = { vm.test(activity, "android_media_control") }, enabled = vm.pending == null) { Text("Test media pause") }
            TextButton(onClick = { vm.test(activity, "android_start_timer") }, enabled = vm.pending == null) { Text("Test 30-second timer") }
            TextButton(onClick = { vm.test(activity, "android_set_alarm") }, enabled = vm.pending == null) { Text("Test alarm in two minutes") }
            TextButton(onClick = { vm.test(activity, "android_open_clock") }, enabled = vm.pending == null) { Text("Open clock") }
        }
    }
}
