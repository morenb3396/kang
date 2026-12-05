package xyz.mpv.rex.ui.browser.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.mpv.rex.domain.network.NetworkConnection
import xyz.mpv.rex.domain.network.NetworkProtocol
import xyz.mpv.rex.kang.server.DiscoveredSmbHost
import xyz.mpv.rex.kang.server.SmbConnectionTestResult
import xyz.mpv.rex.kang.server.SmbLanTools

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SmbConnectionAssistSection(
  protocol: NetworkProtocol,
  buildDraftConnection: () -> NetworkConnection,
  canTest: Boolean,
  onSelectHost: (ip: String, suggestedName: String?) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var scanning by remember { mutableStateOf(false) }
  var discoveredHosts by remember { mutableStateOf<List<DiscoveredSmbHost>?>(null) }
  var testing by remember { mutableStateOf(false) }
  var testResult by remember { mutableStateOf<SmbConnectionTestResult?>(null) }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (protocol == NetworkProtocol.SMB) {
        OutlinedButton(
          onClick = {
            if (scanning) return@OutlinedButton
            scanning = true
            discoveredHosts = null
            scope.launch {
              try {
                discoveredHosts = SmbLanTools.discoverSmbHosts(context)
              } finally {
                scanning = false
              }
            }
          },
          enabled = !scanning,
          shape = CircleShape,
          modifier = Modifier.weight(1f),
        ) {
          if (scanning) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Text("扫描中…", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
          } else {
            Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
            Text("扫描局域网", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
          }
        }
      }

      FilledTonalButton(
        onClick = {
          if (testing) return@FilledTonalButton
          testing = true
          testResult = null
          scope.launch {
            try {
              testResult = SmbLanTools.testConnection(buildDraftConnection())
            } finally {
              testing = false
            }
          }
        },
        enabled = canTest && !testing,
        shape = CircleShape,
        modifier = Modifier.weight(1f),
      ) {
        if (testing) {
          CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
          Text("测试中…", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
        } else {
          Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
          Text("测试连接", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
      }
    }

    AnimatedVisibility(visible = discoveredHosts != null) {
      val hosts = discoveredHosts.orEmpty()
      if (hosts.isEmpty()) {
        Text(
          text = "当前局域网未扫描到开放 SMB(445) 的设备，请确认已连入同一 Wi-Fi 或手动输入 IP。",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = "发现 ${hosts.size} 台 SMB 设备（点击填入 IP）：",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
          )
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            hosts.forEach { host ->
              val label = if (!host.hostName.isNullOrBlank()) {
                "${host.ip} (${host.hostName.substringBefore('.')} · ${host.latencyMs}ms)"
              } else {
                "${host.ip} (${host.latencyMs}ms)"
              }
              AssistChip(
                onClick = {
                  onSelectHost(host.ip, host.hostName?.substringBefore('.'))
                },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
              )
            }
          }
        }
      }
    }

    AnimatedVisibility(visible = testResult != null) {
      testResult?.let { res ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = if (res.success) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = if (res.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = res.message,
            style = MaterialTheme.typography.bodySmall,
            color = if (res.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Medium,
          )
        }
      }
    }
  }
}
