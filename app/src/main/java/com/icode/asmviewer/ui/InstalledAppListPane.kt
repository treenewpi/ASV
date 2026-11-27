package com.icode.asmviewer.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.icode.asmviewer.R
import com.icode.asmviewer.data.InstalledAppEntry
import com.icode.asmviewer.data.InstalledApps
import com.icode.asmviewer.data.OemInstalledAppsPermission
import com.icode.asmviewer.data.ViewerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun InstalledAppListPane(viewModel: ViewerViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val self = context.packageName
    val pm = context.packageManager
    var oemState by remember { mutableStateOf(InstalledApps.oemInstalledAppsPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        oemState = InstalledApps.oemInstalledAppsPermission(context)
        viewModel.refreshInstalledApps(pm, self)
    }

    LaunchedEffect(self) {
        if (oemState == OemInstalledAppsPermission.NeedsRequest) {
            permissionLauncher.launch(InstalledApps.GET_INSTALLED_APPS_PERMISSION)
        }
        viewModel.refreshInstalledApps(pm, self)
    }

    val apps = viewModel.installedApps
    val loading = viewModel.installedAppsLoading || apps == null
    val q = viewModel.installedAppQuery.trim()
    val filtered = remember(apps, q) {
        val list = apps.orEmpty()
        if (q.isEmpty()) list
        else {
            val needle = q.lowercase()
            list.filter { it.label.lowercase().contains(needle) || it.packageName.lowercase().contains(needle) }
        }
    }
    Column(modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.installed_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        OutlinedTextField(
            value = viewModel.installedAppQuery,
            onValueChange = viewModel::updateInstalledAppQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            singleLine = true,
            label = { Text(stringResource(R.string.installed_search)) },
        )
        if (loading) {
            Box(Modifier.fillMaxSize().testTag("installed_loading"), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.installed_loading), style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@Column
        }
        Text(
            stringResource(R.string.installed_count, filtered.size),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        val onlySelf = apps.orEmpty().isEmpty() || apps.orEmpty().all { it.packageName == self }
        if (oemState == OemInstalledAppsPermission.NeedsRequest && onlySelf) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.installed_need_permission), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { permissionLauncher.launch(InstalledApps.GET_INSTALLED_APPS_PERMISSION) }) {
                    Text(stringResource(R.string.installed_grant))
                }
                TextButton(onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", self, null))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }) {
                    Text(stringResource(R.string.installed_open_settings))
                }
            }
        } else if (filtered.isEmpty()) {
            Text(
                stringResource(R.string.installed_empty),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            )
        }
        LazyColumn(modifier = Modifier.navigationBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(filtered, key = { it.packageName }) { app ->
                InstalledRow(app) { viewModel.importInstalledApp(app) }
            }
        }
    }
}

@Composable
private fun InstalledRow(app: InstalledAppEntry, onClick: () -> Unit) {
    val context = LocalContext.current
    var icon by remember(app.packageName) { mutableStateOf(app.icon) }
    LaunchedEffect(app.packageName) {
        if (icon == null) {
            icon = withContext(Dispatchers.IO) { InstalledApps.loadIcon(context.packageManager, app.packageName) }
        }
    }
    ListItem(
        headlineContent = { Text(app.label) },
        supportingContent = { Text(app.packageName, style = MaterialTheme.typography.labelSmall) },
        leadingContent = {
            val bmp = icon
            if (bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Box(Modifier.size(40.dp))
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
