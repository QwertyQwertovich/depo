package de.depo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class Actions(
    val install: (List<AppInfo>) -> Unit, val launch: (AppInfo) -> Unit, val remove: (AppInfo) -> Unit,
    val url: (String) -> Unit, val share: (String) -> Unit, val detail: (AppInfo) -> Unit,
    val installVersion: (AppInfo, Release) -> Unit, val saveFile: (AppInfo, Release) -> Unit,
)

private val Card = RoundedCornerShape(20.dp)

@Composable
fun MainScreen(tab: Int, onTab: (Int) -> Unit, act: Actions, notify: Boolean, onNotify: (Boolean) -> Unit, onRefresh: () -> Unit) {
    val updates = Store.updates()
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                val names = listOf(tr("Приложения", "Apps") to R.drawable.ic_apps, tr("Сайты", "Sites") to R.drawable.ic_web, tr("Обновления", "Updates") to R.drawable.ic_update)
                names.forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(tab == i, { onTab(i) }, label = { Text(name) }, icon = {
                        BadgedBox({ if (i == 2 && updates.isNotEmpty()) Badge { Text("${updates.size}") } }) { Icon(painterResource(icon), null) }
                    })
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(tr("Депо", "Depo"), tr("Сайты", "Sites"), tr("Обновления", "Updates"))[tab], fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (Store.refreshing) Box(Modifier.size(48.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp) }
                else IconButton(onRefresh) { Icon(Icons.Default.Refresh, tr("Проверить релизы", "Check releases")) }
            }
            if (Store.offline) Text(
                tr("Нет связи с GitHub, показано то, что загружено раньше", "No connection to GitHub, showing what was loaded earlier"), Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.error, fontSize = 13.sp,
            )
            when (tab) { 0 -> AppsTab(act, updates.size) { onTab(2) }; 1 -> SitesTab(act); else -> UpdatesTab(updates, act, notify, onNotify) }
        }
    }
}

@Composable
private fun AppsTab(act: Actions, updates: Int, toUpdates: () -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val found = Store.catalog.apps.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.tagline.contains(q.trim(), true) }
    TextField(
        q, { q = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true, shape = RoundedCornerShape(28.dp), placeholder = { Text(tr("Найти приложение", "Find an app")) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Default.Clear, tr("Очистить", "Clear")) } },
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    )
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (q.isBlank()) item { Depot(act) }
        if (updates > 0 && q.isBlank()) item {
            Surface(toUpdates, shape = Card, color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_update), null); Spacer(Modifier.width(12.dp))
                    Text(tr("Есть обновления: $updates", "Updates available: $updates"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text(tr("Показать", "Show"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (found.isEmpty()) item { Note(tr("Ничего не нашлось", "Nothing found")) }
        found.groupBy { it.category }.forEach { (cat, apps) ->
            item(cat) { Header(cat) }
            items(apps, { it.id }) { AppRow(it, act) }
        }
    }
}

private val Wall = Brush.verticalGradient(listOf(Color(0xFF17694E), Color(0xFF0A3B2C)))
private val Lamp = Color(0xFFFFC53D)
private val Gate = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)

/** Фасад депо: за каждыми воротами своё приложение, из-под ворот выходят рельсы. */
@Composable
private fun Depot(act: Actions) {
    val apps = Store.catalog.apps.filter { it.pkg != Store.ctx.packageName }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Wall)) {
        Text(tr("Все на путях", "All on track"), Modifier.padding(20.dp, 18.dp, 20.dp, 0.dp), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(tr("Приложений: ${apps.size}. Выбирайте ворота", "Apps: ${apps.size}. Pick a gate"), Modifier.padding(20.dp, 2.dp, 20.dp, 14.dp), color = Color(0xFFBFE3D4), fontSize = 14.sp)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(apps, { it.id }) { a ->
                Column(Modifier.width(82.dp).clip(Gate).clickable { act.detail(a) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(82.dp, 96.dp).clip(Gate).background(Brush.verticalGradient(listOf(Color(0xFF06261C), Color(0xFF2B4A2E)))), Alignment.Center) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(22.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Lamp))
                        Box(Modifier.offset(y = 7.dp)) { AppIcon(a.id, a.name, a.iconUrl, 56.dp) }
                    }
                    Canvas(Modifier.size(82.dp, 26.dp)) {
                        val rail = Color(0xFFD9E6DF); val sleeper = Color(0xFF062A1F)
                        for (n in 0..2) { val y = size.height * (0.2f + n * 0.3f); val w = size.width * (0.20f + n * 0.035f); drawLine(sleeper, Offset(size.width / 2 - w, y), Offset(size.width / 2 + w, y), 5f) }
                        drawLine(rail, Offset(size.width * 0.38f, 0f), Offset(size.width * 0.32f, size.height), 4f)
                        drawLine(rail, Offset(size.width * 0.62f, 0f), Offset(size.width * 0.68f, size.height), 4f)
                    }
                }
            }
        }
    }
}

@Composable
private fun netImage(url: String): ImageBitmap? {
    val img by produceState<ImageBitmap?>(null, url) { value = withContext(Dispatchers.IO) { fetchImage(Store.ctx, url) } }
    return img
}

/** Лента скриншотов; нажатие открывает их на весь экран. */
@Composable
private fun Shots(a: AppInfo) {
    var open by rememberSaveable(a.id) { mutableStateOf(-1) }
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(a.shots) { n ->
            val img = netImage(a.shot(n + 1))
            Box(
                Modifier.height(330.dp).aspectRatio(0.45f).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)).clickable { open = n },
            ) { if (img != null) Image(img, tr("Скриншот ${n + 1}", "Screenshot ${n + 1}"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
    if (open >= 0) Dialog({ open = -1 }, DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(open) { a.shots }
        HorizontalPager(pager, Modifier.fillMaxSize().background(Color(0xF2050B09))) { n ->
            Box(Modifier.fillMaxSize().clickable { open = -1 }.padding(16.dp), Alignment.Center) { netImage(a.shot(n + 1))?.let { Image(it, null, Modifier.clip(RoundedCornerShape(20.dp))) } }
        }
    }
}

@Composable
private fun Header(s: String) = Text(s, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)

@Composable
private fun Note(s: String) = Text(s, Modifier.fillMaxWidth().padding(4.dp, 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun AppRow(a: AppInfo, act: Actions, versions: Boolean = false) {
    Surface({ act.detail(a) }, shape = Card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(a.id, a.name, a.iconUrl, 56.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(a.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = if (versions) "${Store.installed[a.pkg]} → ${Store.latest(a)?.version}" else a.tagline
                    Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                MainButton(a, act, Modifier)
            }
            Progress(a, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp))
        }
    }
}

/** Одна кнопка на все состояния приложения. */
@Composable
private fun MainButton(a: AppInfo, act: Actions, modifier: Modifier) {
    val pad = PaddingValues(horizontal = 14.dp)
    if (Store.work.containsKey(a.id)) { CircularProgressIndicator(Modifier.padding(horizontal = 14.dp).size(24.dp), strokeWidth = 3.dp); return }
    when (Store.status(a)) {
        Status.INSTALL -> Button({ act.install(listOf(a)) }, modifier, contentPadding = pad) { Text(tr("Установить", "Install")) }
        Status.UPDATE -> Button({ act.install(listOf(a)) }, modifier, contentPadding = pad) { Text(tr("Обновить", "Update")) }
        Status.CURRENT -> if (a.pkg != Store.ctx.packageName) FilledTonalButton({ act.launch(a) }, modifier, contentPadding = pad) { Text(tr("Открыть", "Open")) }
        Status.TOO_OLD -> Muted(tr("Нужен Android\nновее", "Needs a newer\nAndroid"))
        Status.SOON -> Muted(if (Store.releases[a.id] == null) tr("Нет данных", "No data") else tr("Ждёт релиза", "No release yet"))
    }
}

@Composable
private fun Muted(s: String) = Text(s, Modifier.padding(end = 4.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Progress(a: AppInfo, modifier: Modifier) {
    val w = Store.work[a.id]; val err = Store.errors[a.id]
    if (w != null) Column(modifier.fillMaxWidth()) {
        val p = w.progress
        Text(if (p != null) "${w.label}: ${(p * 100).toInt()}%" else w.label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        if (p != null) LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (err != null) Text(err, modifier, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun SitesTab(act: Actions) {
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ShareStore(act) }
        items(Store.catalog.sites, { it.id }) { s ->
            Surface({ act.url(s.url) }, shape = Card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(s.id, s.name, s.iconUrl, 56.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(s.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(s.tagline, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp)
                    }
                    IconButton({ act.share(s.url) }) { Icon(Icons.Default.Share, tr("Поделиться", "Share"), Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun ShareStore(act: Actions) {
    Row(Modifier.fillMaxWidth().clip(Card).background(Wall).clickable { act.url("$SITE/") }.padding(16.dp, 12.dp, 4.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("«Депо» в браузере", "Depo in the browser"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(tr("Все приложения на одной странице, удобно отправить друзьям", "All the apps on one page, easy to send to friends"), color = Color(0xFFBFE3D4), fontSize = 13.sp, lineHeight = 17.sp)
        }
        IconButton({ act.share("$SITE/") }) { Icon(Icons.Default.Share, tr("Поделиться", "Share"), tint = Lamp) }
    }
}

@Composable
private fun UpdatesTab(updates: List<AppInfo>, act: Actions, notify: Boolean, onNotify: (Boolean) -> Unit) {
    val here = Store.catalog.apps.filter { Store.status(it) == Status.CURRENT }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().clip(Card).clickable { onNotify(!notify) }.background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp, 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Сообщать о новых версиях и приложениях", "Notify me about new versions and apps"), Modifier.weight(1f)); Switch(notify, onNotify)
            }
        }
        if (updates.isEmpty()) item { Note(tr("Новых версий нет", "No new versions")) }
        else {
            if (updates.size > 1) item { Button({ act.install(updates) }, Modifier.fillMaxWidth(), enabled = Store.work.isEmpty()) { Text(tr("Обновить все", "Update all")) } }
            items(updates, { it.id }) { AppRow(it, act, versions = true) }
        }
        if (here.isNotEmpty()) {
            item { Header(tr("Установлены", "Installed")) }
            items(here, { "h" + it.id }) { a ->
                Row(Modifier.fillMaxWidth().clip(Card).clickable { act.detail(a) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.id, a.name, a.iconUrl, 40.dp)
                    Text(a.name, Modifier.weight(1f).padding(horizontal = 12.dp))
                    Muted(Store.installed[a.pkg].orEmpty())
                }
            }
        }
    }
}

@Composable
fun DetailScreen(a: AppInfo, act: Actions, back: () -> Unit) {
    val rels = Store.releases[a.id].orEmpty(); val rel = rels.firstOrNull()
    val have = Store.installed[a.pkg]
    val tint = remember(a.color) { runCatching { Color(android.graphics.Color.parseColor(a.color)) }.getOrDefault(Color(0xFF12805C)) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column {
            // Шапка закреплена: «Назад» всегда под рукой, текст не заезжает под часы
            Column(Modifier.background(tint.copy(alpha = 0.34f)).statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp)) {
                    IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад", "Back")) }
                    Spacer(Modifier.weight(1f))
                    IconButton({ act.share("${a.name}: ${a.page}") }) { Icon(Icons.Default.Share, tr("Поделиться", "Share")) }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.34f), Color.Transparent)))) {
                Row(Modifier.padding(20.dp, 8.dp, 20.dp, 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.id, a.name, a.iconUrl, 84.dp)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(a.name, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                        Text(a.tagline, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 20.sp)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    MainButton(a, act, Modifier.weight(1f))
                    if (have != null && a.pkg != Store.ctx.packageName) {
                        if (Store.status(a) == Status.UPDATE) FilledTonalButton({ act.launch(a) }) { Text(tr("Открыть", "Open")) }
                        OutlinedButton({ act.remove(a) }) { Text(tr("Удалить", "Uninstall")) }
                    }
                }
                if (Store.work.containsKey(a.id) || Store.errors.containsKey(a.id)) Progress(a, Modifier)
                Row(Modifier.fillMaxWidth().clip(Card).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 14.dp)) {
                    Fact(tr("На телефоне", "On the phone"), have ?: tr("нет", "none"), Modifier.weight(1f))
                    Fact(tr("На GitHub", "On GitHub"), rel?.version ?: tr("нет", "none"), Modifier.weight(1f))
                    Fact(tr("Размер", "Size"), if (rel != null && rel.size > 0) sizeText(rel.size) else "—", Modifier.weight(1f))
                }
                if (have != null && rel != null && compareVersions(have, rel.version) > 0) Muted(tr("На телефоне стоит сборка новее, чем в релизах", "The phone has a newer build than the releases"))
            }
            if (a.shots > 0) { Spacer(Modifier.height(18.dp)); Shots(a) }
            Column(Modifier.padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(Modifier.height(2.dp))
                Text(a.about, lineHeight = 22.sp)
                if (rel != null && rel.notes.isNotBlank()) Column {
                    Text(tr("Что нового", "What's new"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    if (rel.date.isNotEmpty()) Muted(tr("Версия ${rel.version} от ${dateText(rel.date)}", "Version ${rel.version}, ${dateText(rel.date)}"))
                    Expandable(remember(rel.notes) { plainNotes(rel.notes) })
                }
                if (rels.size > 1) Versions(a, rels.drop(1), have, act)
                TextButton({ act.url(a.sourceUrl) }, contentPadding = PaddingValues(0.dp)) {
                    Text(tr("Страница на GitHub", "Source on GitHub")); Spacer(Modifier.width(6.dp)); Icon(painterResource(R.drawable.ic_out), null, Modifier.size(16.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
            }
        }
    }
}

/** Прошлые версии: каждую можно поставить или сохранить файлом. */
@Composable
private fun Versions(a: AppInfo, old: List<Release>, have: String?, act: Actions) {
    var all by rememberSaveable(a.id) { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Release?>(null) }
    Column {
        Text(tr("Прошлые версии", "Earlier versions"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        (if (all) old else old.take(5)).forEach { r ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { act.url(releasePage(a, r)) }.padding(vertical = 8.dp)) {
                    Text(r.version)
                    Muted(listOf(if (r.date.isEmpty()) "" else dateText(r.date), if (r.size > 0) sizeText(r.size) else "").filter { it.isNotEmpty() }.joinToString(" · "))
                }
                TextButton({ act.saveFile(a, r) }) { Text(tr("Скачать", "Download")) }
                if (have != null && compareVersions(have, r.version) == 0) Muted(tr("Стоит", "Installed"))
                else TextButton({ if (have != null && compareVersions(have, r.version) > 0) ask = r else act.installVersion(a, r) }, enabled = !Store.work.containsKey(a.id)) { Text(tr("Установить", "Install")) }
            }
        }
        if (old.size > 5 && !all) TextButton({ all = true }, contentPadding = PaddingValues(0.dp)) { Text(tr("Показать все: ${old.size}", "Show all: ${old.size}")) }
    }
    ask?.let { r ->
        val self = a.pkg == Store.ctx.packageName
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("${a.name} ${r.version}") },
            text = {
                Text(tr("На телефоне стоит версия $have. Android не ставит старую версию поверх новой: сначала нужно удалить приложение, и его данные сотрутся.",
                    "Version $have is installed. Android does not install an older version over a newer one: the app has to be uninstalled first, and its data will be erased.") +
                    if (self) tr(" Сохраните файл заранее.", " Save the file first.") else tr(" После удаления нажмите «Установить» ещё раз.", " After that, tap Install again."))
            },
            confirmButton = { TextButton({ ask = null; act.saveFile(a, r) }) { Text(tr("Только скачать", "Just download")) } },
            dismissButton = { if (!self) TextButton({ ask = null; act.remove(a) }) { Text(tr("Удалить $have", "Uninstall $have"), color = MaterialTheme.colorScheme.error) } },
        )
    }
}

@Composable
private fun Expandable(text: String) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var long by remember(text) { mutableStateOf(false) }
    Text(text, Modifier.padding(top = 8.dp), lineHeight = 22.sp, maxLines = if (open) Int.MAX_VALUE else 7, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) long = true })
    if (long) TextButton({ open = !open }, contentPadding = PaddingValues(0.dp)) { Text(if (open) tr("Свернуть", "Show less") else tr("Показать целиком", "Show all")) }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Из ссылки на файл .../releases/download/<tag>/<file> получается страница этого релиза. */
private fun releasePage(a: AppInfo, r: Release) = "https://github.com/${a.repo}/releases/tag/" + r.url.substringAfter("/releases/download/").substringBefore('/')

private fun sizeText(b: Long) = if (b < 1048576) tr("${b / 1024} КБ", "${b / 1024} KB") else String.format(UI_LOCALE, tr("%.1f МБ", "%.1f MB"), b / 1048576.0)

private fun dateText(iso: String) = iso.split('-').let { if (it.size == 3) "${it[2]}.${it[1]}.${it[0]}" else iso }
