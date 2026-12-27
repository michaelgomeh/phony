package app.phony.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import app.phony.data.*
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private val PHONE_TYPES = listOf(2 to "Mobile", 1 to "Home", 3 to "Work", 12 to "Main", 7 to "Other")
private val EMAIL_TYPES = listOf(1 to "Home", 2 to "Work", 3 to "Other")

class EditState(val old: Draft?, start: Draft) {
    var d by mutableStateOf(start.copy(
        phones = start.phones.ifEmpty { listOf(Field(null, "", 2)) }, emails = start.emails.ifEmpty { listOf(Field(null, "", 1)) }))
    var photo by mutableStateOf<Bitmap?>(null)
    var dropPhoto by mutableStateOf(false)
    var saving by mutableStateOf(false)
    private val before = d
    val changed get() = d != before || photo != null || dropPhoto
    val ready get() = !saving && (d.first.isNotBlank() || d.last.isNotBlank() || d.phones.any { it.value.isNotBlank() } || d.emails.any { it.value.isNotBlank() })
    val hasPhoto get() = photo != null || (d.photo != null && !dropPhoto)
    fun jpeg(): ByteArray? = photo?.let { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray() }
}

private sealed interface Ask { data object Photo : Ask; data object Account : Ask; data object Delete : Ask; data object Discard : Ask; data class Type(val phone: Boolean, val i: Int) : Ask }

@Composable
fun Editor(
    s: EditState, accounts: List<Acct>, syncOff: Boolean, onClose: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit, onGallery: () -> Unit, onCamera: () -> Unit, onOtherAccount: () -> Unit, onSyncSettings: () -> Unit,
) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    val leave = { if (s.changed && !s.saving) ask = Ask.Discard else onClose() }
    BackHandler(onBack = leave)
    val d = s.d; val isNew = d.contactId == null
    fun phones(f: (List<Field>) -> List<Field>) { s.d = s.d.copy(phones = f(s.d.phones)) }
    fun emails(f: (List<Field>) -> List<Field>) { s.d = s.d.copy(emails = f(s.d.emails)) }
    Box(Modifier.fillMaxSize().background(C.ground)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Head(if (isNew) "New contact" else "Edit contact", leave) { Small("Save", enabled = s.ready, onClick = onSave) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(14.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp).tap(if (s.hasPhoto) "Change photo" else "Add photo") { ask = Ask.Photo }) {
                    if (s.hasPhoto) {
                        s.photo?.let { Image(it.asImageBitmap(), null, Modifier.size(112.dp).clip(CircleShape), contentScale = ContentScale.Crop) } ?: Face("${d.first} ${d.last}", d.photo, 112.dp)
                        Box(Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).size(52.dp).clip(CircleShape).background(C.ground).padding(4.dp).clip(CircleShape).background(C.msg), Alignment.Center) { Ic(I.camera, 22, C.ink) }
                    } else Column(Modifier.size(112.dp).clip(CircleShape).background(C.field), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Ic(I.camera, 32); T("Add photo", 15, weight = 500, most = 1.1f) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val k = KeyboardOptions(KeyboardCapitalization.Words)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { T("First name", 15, color = C.soft); Input(d.first, { s.d = s.d.copy(first = it) }, Modifier.fillMaxWidth(), label = "First name", keyboard = k) }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { T("Last name", 15, color = C.soft); Input(d.last, { s.d = s.d.copy(last = it) }, Modifier.fillMaxWidth(), label = "Last name", keyboard = k) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("Phone", 15, color = C.soft)
                    d.phones.forEachIndexed { i, f -> Typed(f, PHONE_TYPES, "Number", KeyboardType.Phone, { ask = Ask.Type(true, i) }, { v -> phones { it.mapIndexed { j, x -> if (j == i) x.copy(value = v) else x } } }) { phones { it.filterIndexed { j, _ -> j != i } } } }
                    AddLine("Add number") { phones { it + Field(null, "", if (it.any { x -> x.type == 2 }) 3 else 2) } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("Email", 15, color = C.soft)
                    d.emails.forEachIndexed { i, f -> Typed(f, EMAIL_TYPES, "Email", KeyboardType.Email, { ask = Ask.Type(false, i) }, { v -> emails { it.mapIndexed { j, x -> if (j == i) x.copy(value = v) else x } } }) { emails { it.filterIndexed { j, _ -> j != i } } } }
                    if (d.emails.none { it.value.isBlank() }) AddLine("Add email") { emails { it + Field(null, "", 1) } }
                }
                val canMove = d.rawId == null
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).background(C.panel).then(if (canMove) Modifier.tap { ask = Ask.Account } else Modifier).padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        T(if (d.account.google) "Saves to Google" else "Saves to", 15, color = C.soft)
                        T(d.account.name ?: "This phone only", 17, weight = 500)
                    }
                    if (canMove) Ic(I.down, 20)
                }
                if (syncOff) Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Contacts sync is off for this account, so changes stay on the phone.", 15, Modifier.weight(1f), color = C.msg.words(), lines = 6)
                    Box(Modifier.tap(onClick = onSyncSettings).padding(12.dp)) { T("Turn on", 16, weight = 600, underline = true) }
                }
                if (!isNew) Box(Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).tap { ask = Ask.Delete }, Alignment.Center) { T("Delete contact", 17, weight = 600, color = C.missed) }
            }
        }
        val close = { ask = null }
        when (val a = ask) {
            null -> Unit
            Ask.Photo -> Sheet(close) {
                SheetTitle(if (d.first.isBlank()) "Photo" else "Photo for ${d.first}")
                Option("Choose from gallery") { close(); onGallery() }
                Option("Take a photo") { close(); onCamera() }
                if (s.hasPhoto) Option("Remove photo") { close(); s.photo = null; s.dropPhoto = d.photo != null }
                SheetCancel(onClick = close)
            }
            Ask.Account -> Sheet(close) {
                SheetTitle("Save new contacts to")
                accounts.forEach { x -> Option("Google", x.name, right = { if (x == d.account) Ic(I.check, 24, C.ink) }) { s.d = s.d.copy(account = x); close() } }
                Option(if (accounts.isEmpty()) "Google account" else "Another Google account", "Choose or add one") { close(); onOtherAccount() }
                Option("This phone only", "Not backed up or synced", right = { if (d.account.name == null) Ic(I.check, 24, C.ink) }) { s.d = s.d.copy(account = Acct.PHONE); close() }
                SheetCancel(onClick = close)
            }
            Ask.Discard -> Sheet(close) {
                SheetTitle("Leave without saving?")
                Big("Keep editing", bg = C.ink, fg = C.white, onClick = close)
                Big("Discard changes", bg = C.option, fg = C.danger) { close(); onClose() }
            }
            Ask.Delete -> Sheet(close) {
                val name = "${d.first} ${d.last}".trim().ifEmpty { "this contact" }
                SheetTitle("Delete $name?")
                T("${d.first.ifBlank { "The contact" }} is removed from this phone" + (if (d.account.google) " and from your Google account" else "") + ". Past calls and messages stay in Recents.", 17, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), color = C.ink, lines = 9, lineHeight = 25.sp)
                Big("Delete contact", bg = C.danger, fg = C.white) { close(); onDelete() }
                SheetCancel(onClick = close)
            }
            is Ask.Type -> Sheet(close) {
                SheetTitle("Type")
                (if (a.phone) PHONE_TYPES else EMAIL_TYPES).forEach { (t, l) ->
                    val f = (if (a.phone) d.phones else d.emails).getOrNull(a.i)
                    Option(l, right = { if (f?.type == t) Ic(I.check, 24, C.ink) }) {
                        val set = { x: List<Field> -> x.mapIndexed { j, y -> if (j == a.i) y.copy(type = t, custom = null) else y } }
                        if (a.phone) phones(set) else emails(set)
                        close()
                    }
                }
                SheetCancel(onClick = close)
            }
        }
    }
}

@Composable
private fun AddLine(text: String, onClick: () -> Unit) =
    Row(Modifier.height(44.dp).tap(onClick = onClick), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Ic(I.add, 22); T(text, 17, weight = 500) }

@Composable
private fun Typed(f: Field, types: List<Pair<Int, String>>, hint: String, k: KeyboardType, onType: () -> Unit, onValue: (String) -> Unit, onRemove: () -> Unit) {
    val label = types.firstOrNull { it.first == f.type }?.second ?: (if (k == KeyboardType.Phone) android.provider.ContactsContract.CommonDataKinds.Phone.getTypeLabel(LocalContext.current.resources, f.type, f.custom) else f.custom ?: "Other").toString()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.width(104.dp).height(52.dp).clip(RoundedCornerShape(16.dp)).background(C.panel).tap("Type: $label", onClick = onType).padding(start = 14.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) { T(label, 16, Modifier.weight(1f), most = 1.1f); Ic(I.down, 18) }
        Input(f.value, onValue, Modifier.weight(1f), hint, keyboard = KeyboardOptions(keyboardType = k))
        if (f.value.isNotEmpty()) Box(Modifier.size(32.dp, 48.dp).tap("Remove $label", onClick = onRemove), Alignment.Center) { Ic(I.close, 20, C.quiet) }
    }
}

/** Move and zoom a picture inside a circle. */
@Composable
fun Crop(b: Bitmap, onCancel: () -> Unit, onDone: (Bitmap) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
    val side = constraints.maxWidth.toFloat()
    val fit = side / minOf(b.width, b.height)
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset((side - b.width * fit) / 2, (side - b.height * fit) / 2)) }
    fun held(o: Offset, z: Float) = Offset(o.x.coerceIn(side - b.width * fit * z, 0f), o.y.coerceIn(side - b.height * fit * z, 0f))
    val img = remember(b) { b.asImageBitmap() }
    Column(Modifier.fillMaxSize()) {
        Head("Place the photo", onCancel) { Small("Use") {
            val out = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888)
            val k = OUT / side
            android.graphics.Canvas(out).drawBitmap(b, Matrix().apply { postScale(fit * zoom * k, fit * zoom * k); postTranslate(move.x * k, move.y * k) }, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            onDone(out)
        } }
        Spacer(Modifier.weight(1f))
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).pointerInput(b) {
            detectTransformGestures { at, pan, z, _ ->
                val nz = (zoom * z).coerceIn(1f, 6f)
                move = held(at - (at - move) * (nz / zoom) + pan, nz); zoom = nz
            }
        }) { drawImage(img, dstOffset = IntOffset(move.x.roundToInt(), move.y.roundToInt()), dstSize = IntSize((b.width * fit * zoom).roundToInt(), (b.height * fit * zoom).roundToInt())) }
        Spacer(Modifier.weight(1f))
        T("Drag to move, pinch to zoom", 16, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 24.dp), color = C.soft)
    }
}
private const val OUT = 720

/** Decodes a picture at a sensible size, turned the right way up. */
fun decode(c: android.content.Context, u: Uri): Bitmap? = runCatching {
    android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        val big = max(info.size.width, info.size.height)
        if (big > 2000) d.setTargetSize(info.size.width * 2000 / big, info.size.height * 2000 / big)
    }
}.getOrNull()
