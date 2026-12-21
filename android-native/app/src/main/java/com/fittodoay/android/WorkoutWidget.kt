package com.fittodoay.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

// Mirror update_workout_status: synced log responses update logs, not the cached day status.
internal fun widgetAvailable(plan: JSONObject, date: String, saving: Int): Boolean {
    if (saving != 0 || plan.optInt("id") <= 0 || plan.text("date") != date) return false
    val logged = plan.array("logs").filter { it.optInt("id") > 0 && !it.optBoolean("queued") }
        .map { it.optInt("template_exercise") to it.optInt("set_index") }.toSet()
    val expected = plan.array("folders").flatMap { it.array("templates") }.flatMap { it.array("exercises") }
        .filter { it.optBoolean("is_active", true) }
        .flatMap { exercise -> exercise.array("sets").map { exercise.optInt("template_exercise_id") to it.optInt("set_index") } }
    if (plan.finishedEarly) return expected.any { it in logged } && plan.array("logs").none { it.optBoolean("queued") }
    return expected.isNotEmpty() && logged.containsAll(expected)
}

fun workoutWidgetPath(date: String): String = "/api/workouts/widget/?date=$date"
fun widgetFileName(date: String): String = "workout-$date.png"

data class WidgetShareContract(val mimeType: String, val fileName: String, val grantReadPermission: Boolean)
fun widgetShareContract(date: String) = WidgetShareContract("image/png", widgetFileName(date), grantReadPermission = true)

/** ACTION_SEND with a FileProvider URI; the receiver gets temporary read access. */
fun widgetShareIntent(uri: Uri?, date: String): Intent = Intent(Intent.ACTION_SEND).apply {
    val contract = widgetShareContract(date)
    type = contract.mimeType
    uri?.let { putExtra(Intent.EXTRA_STREAM, it) }
    putExtra(Intent.EXTRA_SUBJECT, "Итоги тренировки $date")
    if (contract.grantReadPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

class WorkoutWidgetStore(private val context: Context) {
    private val directory = File(context.cacheDir, "widgets").apply { mkdirs() }
    fun preview(date: String, bytes: ByteArray): File {
        val file = File(directory, widgetFileName(date))
        file.writeBytes(bytes)
        return file
    }
    fun shareUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.widgetprovider", file)
    /** Persist a copy to the public Pictures collection so it survives cache eviction. */
    fun saveToGallery(date: String, bytes: ByteArray): Uri {
        val name = widgetFileName(date)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FitTODOay")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw LocalStorageException("Не удалось сохранить изображение в галерею")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw LocalStorageException("Не удалось записать изображение")
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (error: Exception) { resolver.delete(uri, null, null); throw error }
    }
}
