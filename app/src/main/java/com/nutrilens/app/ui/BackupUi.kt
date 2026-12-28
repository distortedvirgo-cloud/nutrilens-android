package com.nutrilens.app.ui

import android.app.Application
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nutrilens.app.NutriLensApplication
import com.nutrilens.app.bg.BackupWorker
import com.nutrilens.app.data.Backup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.text.DateFormat

internal class BackupViewModel(app: Application) : AndroidViewModel(app) {
    private val context = getApplication<NutriLensApplication>()
    var automatic by mutableStateOf(BackupWorker.enabled(context))
        private set
    var folder by mutableStateOf(BackupWorker.folder(context))
        private set
    var archives by mutableStateOf<List<File>>(emptyList())
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var preview by mutableStateOf<Backup.Preview?>(null)
        private set

    fun refresh() {
        viewModelScope.launch {
            archives = withContext(Dispatchers.IO) { Backup.localFiles(context) }
            error = BackupWorker.lastError(context)
        }
    }

    private fun runOperation(operation: suspend () -> String?) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                message = operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message?.take(160) ?: "Не удалось выполнить операцию"
            } finally {
                busy = false
                refresh()
            }
        }
    }

    fun toggle(value: Boolean) {
        BackupWorker.setEnabled(context, value)
        automatic = value
    }

    fun chooseFolder(uri: Uri?) = runOperation {
        withContext(Dispatchers.IO) { BackupWorker.setFolder(context, uri) }
        folder = uri
        if (uri == null) "Копии будут сохраняться только в приложении"
        else "Следующая автоматическая копия сохранится и в выбранной папке"
    }

    fun export(uri: Uri, withPhotos: Boolean) = runOperation {
        Backup.export(context, uri, withPhotos)
        "Файл сохранён"
    }

    fun inspect(uri: Uri) = runOperation {
        preview = Backup.prepare(context, uri)
        null
    }

    fun inspect(file: File) = runOperation {
        preview = Backup.prepare(context, file)
        null
    }

    fun create() = runOperation {
        Backup.createLocal(context)
        "Копия сохранена в приложении"
    }

    fun restore() {
        val pending = preview ?: return
        preview = null
        runOperation {
            Backup.restore(context, pending)
            "Данные восстановлены"
        }
    }

    fun dismiss() {
        val pending = preview ?: return
        preview = null
        context.appScope.launch(Dispatchers.IO) { pending.staging.deleteRecursively() }
    }

    override fun onCleared() = dismiss()
}

@Composable
internal fun BackupControls(vm: BackupViewModel = viewModel()) {
    val context = LocalContext.current
    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        it?.let { uri -> vm.export(uri, true) }
    }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        it?.let { uri -> vm.export(uri, false) }
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        it?.let { uri -> vm.chooseFolder(uri) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let { uri -> vm.inspect(uri) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Автокопия каждые 3 дня", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        NutriSwitch(vm.automatic, vm::toggle, enabled = !vm.busy)
    }
    Text(
        "В приложении хранятся три последние копии и отдельная копия перед восстановлением. При удалении NutriLens они исчезнут. " +
            "Чтобы перенести данные на другой телефон, сохраните ZIP отдельно.",
        style = MaterialTheme.typography.bodySmall
    )
    if (vm.automatic) {
        vm.folder?.let {
            Text("Дополнительная папка • ${it.lastPathSegment}", style = MaterialTheme.typography.bodyMedium)
            TextAction("Отключить папку", onClick = { vm.chooseFolder(null) }, enabled = !vm.busy)
        }
        SoftButton(
            if (vm.folder == null) "Выбрать папку для автокопий" else "Изменить папку",
            onClick = { chooseFolder.launch(vm.folder) }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()
        )
        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    SoftButton("Создать копию сейчас", vm::create, enabled = !vm.busy, modifier = Modifier.fillMaxWidth())
    vm.archives.forEach { file ->
        val title = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(java.util.Date(file.lastModified()))
        val action = if (file.name == Backup.BEFORE_RESTORE) "До восстановления" else "Восстановить"
        TextAction(
            "$action • $title • ${Formatter.formatShortFileSize(context, file.length())}",
            onClick = { vm.inspect(file) }, enabled = !vm.busy
        )
    }

    Text(
        "ZIP содержит дневник, фото еды, замеры, настройки, рецепты и переписку. " +
            "Храните файл в личной папке. Ключи ИИ, секрет рейтинга, фото тела и даты цикла остаются на устройстве.",
        style = MaterialTheme.typography.bodySmall
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SoftButton("Экспорт ZIP", { exportZip.launch("NutriLens-${LocalDate.now()}.zip") }, Modifier.weight(1f), !vm.busy)
        SoftButton("Импорт", { open.launch(arrayOf("*/*")) }, Modifier.weight(1f), !vm.busy)
    }
    TextAction("JSON для веб-версии без фото", {
        exportJson.launch("NutriLens-${LocalDate.now()}.json")
    }, enabled = !vm.busy)
    if (vm.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    vm.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    vm.preview?.let { pending ->
        NutriDialog(
            title = "Восстановить данные?", subtitle = pending.summary,
            confirmText = "Восстановить", destructive = true, onConfirm = vm::restore, onDismiss = vm::dismiss
        )
    }
}
