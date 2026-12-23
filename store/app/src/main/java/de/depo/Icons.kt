package de.depo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private val ready = ConcurrentHashMap<String, ImageBitmap>()
private const val PX = 216

/** Иконка из ресурсов (app_<id>), а для новых записей каталога по ссылке icon. */
@Composable
fun AppIcon(id: String, name: String, url: String, size: Dp) {
    val bmp by produceState(ready[id], id, url) { if (value == null) value = withContext(Dispatchers.IO) { load(Store.ctx, id, url) }?.also { ready[id] = it } }
    val shape = RoundedCornerShape(percent = 24)
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(size).clip(shape))
    else Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
        Text(name.take(1), fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@SuppressLint("DiscouragedApi")
private fun load(ctx: Context, id: String, url: String): ImageBitmap? {
    fun res(name: String): Drawable? = ctx.resources.getIdentifier(name, "drawable", ctx.packageName).takeIf { it != 0 }?.let { ctx.getDrawable(it) }
    val fg = res("app_${id}_fg"); val bg = res("app_${id}_bg")
    if (fg != null && bg != null) {
        val out = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        val m = PX / 4 // у адаптивной иконки видна середина: 72 из 108
        val c = Canvas(out)
        for (d in listOf(bg, fg)) { d.setBounds(-m, -m, PX + m, PX + m); d.draw(c) }
        return out.asImageBitmap()
    }
    res("app_$id")?.let { d ->
        val out = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, PX, PX); d.draw(Canvas(out))
        return out.asImageBitmap()
    }
    return if (url.isEmpty()) null else fetchImage(ctx, url)
}

/** Картинка по ссылке; скачанная остаётся в кэше. */
fun fetchImage(ctx: Context, url: String): ImageBitmap? {
    return runCatching {
        val f = File(ctx.cacheDir, "img_" + url.hashCode())
        if (!f.exists()) {
            val bytes = Store.open(url).let { c -> try { if (c.responseCode != 200) return@runCatching null; c.inputStream.use { it.readBytes() } } finally { c.disconnect() } }
            f.writeBytes(bytes)
        }
        BitmapFactory.decodeFile(f.path)?.asImageBitmap()
    }.getOrNull()
}
