package ru.gleb.readingjournal.app

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ru.gleb.readingjournal.data.repository.CoverFiles
import ru.gleb.readingjournal.ui.designsystem.JournalDialog
import ru.gleb.readingjournal.domain.model.PageCountPlan
import ru.gleb.readingjournal.ui.forms.ConflictAnswer
import ru.gleb.readingjournal.ui.forms.ConflictSummary
import ru.gleb.readingjournal.ui.forms.ConflictWizard
import ru.gleb.readingjournal.ui.forms.BookDraft
import ru.gleb.readingjournal.ui.forms.BookForm
import ru.gleb.readingjournal.ui.forms.CoverPreview
import ru.gleb.readingjournal.ui.forms.CoverSelection
import ru.gleb.readingjournal.ui.overview.BookId
import java.util.UUID

internal class LocalBookForm(val original: LocalEdition?) : ViewModel() {
    val id = original?.details?.id ?: BookId(UUID.randomUUID().toString())
    val initial = original?.draft ?: BookDraft()
    var draft by mutableStateOf(initial)
    var saving by mutableStateOf(false)
    var saved by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var preview by mutableStateOf<CoverSelection?>(null)
    var pickerError by mutableStateOf(false)

    var review by mutableStateOf<LocalPageReview?>(null)
    var answers by mutableStateOf(emptyMap<String, ConflictAnswer>())
    var summary by mutableStateOf(false)

    fun needsReview(): Boolean {
        val entry = original?.source ?: return false
        val plan = PageCountPlan(entry, draft.pages.trim().toInt(), draft.initial.trim().toInt())
        if (plan.conflicts.isEmpty()) return false
        val next = LocalPageReview(plan)
        answers = next.defaults
        review = next
        return true
    }

    fun picked(uri: Uri?, resolver: ContentResolver, covers: CoverFiles) {
        if (uri == null) return
        loading = true
        viewModelScope.launch {
            try {
                val selected = covers.preview(resolver, uri)
                preview = CoverSelection(selected.bytes, selected.preview.asImageBitmap())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pickerError = true
            } finally {
                loading = false
            }
        }
    }
}

@Composable
internal fun LocalEditor(
    original: LocalEdition?,
    screen: CatalogState,
    model: CatalogViewModel,
    back: () -> Unit,
    committed: () -> Unit,
) {
    val form = viewModel { LocalBookForm(original) }
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        form.picked(uri, resolver, model.covers)
    }
    LaunchedEffect(form.saved, form.saving) {
        if (form.saved && !form.saving) committed()
    }
    val preview = form.preview
    val review = form.review
    if (review != null) {
        val goBack = {
            if (!form.saving) {
                if (form.summary) form.summary = false else form.review = null
            }
        }
        BackHandler(onBack = goBack)
        if (form.summary) {
            ConflictSummary(review, form.answers,
                onConfirm = { model.save(form, review.repairs(form.answers)) }, onBack = goBack)
        } else {
            ConflictWizard(review, form.answers, { form.answers = it }, { form.summary = true }, goBack)
        }
    } else BookForm(form.initial, form.draft, original != null,
        onChange = { if (!form.saving) form.draft = it }, onPreview = {},
        onSave = { if (!form.needsReview()) model.save(form) }, onBack = back, tags = screen.library.tags,
        stableKey = form.id.value, today = model::today, readOnlyHistory = original != null,
        pickCover = {
            try {
                picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                form.pickerError = true
            } catch (_: SecurityException) {
                form.pickerError = true
            }
        },
    )
    if (preview != null) {
        val cancel = { form.preview = null }
        Dialog(onDismissRequest = cancel,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            androidx.compose.material3.Surface {
                CoverPreview(BitmapPainter(preview.preview), null, cancel) {
                    form.draft = form.draft.copy(coverKey = null, selectedCover = preview)
                    cancel()
                }
            }
        }
    }
    if (form.pickerError) JournalDialog("Обложка не изменена",
        "Не удалось открыть изображение. Выберите доступный файл размером до 24 МБ.",
        onDismiss = { form.pickerError = false })
    if (form.loading || form.saving) Dialog(onDismissRequest = {}) { CircularProgressIndicator() }
}
