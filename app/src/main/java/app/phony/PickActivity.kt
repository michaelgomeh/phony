package app.phony

import android.content.ContentUris
import android.content.Intent
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.phony.data.Contact
import app.phony.data.Repo
import app.phony.ui.*

/** Lets other apps ask for one of the user's contacts. */
class PickActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (!Repo.canContacts) { finish(); return }
        val phone = (intent.type ?: intent.data?.let { contentResolver.getType(it) }).orEmpty().endsWith("phone_v2")
        setContent { Looked {
            val all by Repo.contacts.collectAsState()
            PickList("Choose a contact", all.orEmpty().filter { !phone || it.numbers.isNotEmpty() }, ::finish) { c ->
                val uri = if (phone) contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone._ID), "${Phone.CONTACT_ID}=?", arrayOf("${c.id}"), "${Phone.IS_SUPER_PRIMARY} DESC")?.use {
                    if (it.moveToFirst()) ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, it.getLong(0)) else null
                } else Contacts.getLookupUri(c.id, c.lookup)
                if (uri != null) setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish()
            }
        } }
    }
}

@Composable
fun PickList(title: String, all: List<Contact>, onClose: () -> Unit, onPick: (Contact) -> Unit) {
    var q by remember { mutableStateOf("") }
    val shown = remember(all, q) { search(all, q) }
    Column(Modifier.fillMaxSize().background(C.ground).safeDrawingPadding()) {
        Head(title, onClose)
        LazyColumn(Modifier.weight(1f).padding(top = 12.dp)) {
            items(shown, key = { it.id }) { c ->
                Row(Modifier.fillMaxWidth().height(grown(64)).clickable { onPick(c) }.padding(horizontal = 20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Face(c.name, c.photo, 48.dp); T(c.name, 18, weight = 500) }
            }
        }
        Input(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), "Search", icon = I.search, round = 26)
    }
}
