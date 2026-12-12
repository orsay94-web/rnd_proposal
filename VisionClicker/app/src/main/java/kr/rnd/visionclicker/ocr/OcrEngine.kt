package kr.rnd.visionclicker.ocr

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kr.rnd.visionclicker.engine.Box
import kotlin.coroutines.resume

class TextBox(val text: String, val rect: Box)

/**
 * Google ML Kit 텍스트 인식(한국어+라틴, 기기 내장 모델) 기반 OCR 엔진.
 * 모델이 APK 에 포함되어 있어 네트워크 없이 기기 안에서만 동작한다.
 */
class OcrEngine {
    private val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())

    private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resume(null) }
        addOnCanceledListener { c.resume(null) }
    }

    private suspend fun process(bitmap: Bitmap): Text? =
        recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()

    /** 화면의 모든 텍스트 줄과 위치. */
    suspend fun recognize(bitmap: Bitmap): List<TextBox> {
        val text = process(bitmap) ?: return emptyList()
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            line.boundingBox?.let { r -> TextBox(line.text, Box(r.left, r.top, r.right, r.bottom)) }
        }
    }

    /**
     * [keyword] 가 들어 있는 텍스트의 위치. 공백·대소문자는 무시한다.
     * 단어 단위로 좁힐 수 있으면 단어 상자를, 아니면 줄 상자를 돌려준다.
     */
    suspend fun find(bitmap: Bitmap, keyword: String): Box? {
        val key = normalize(keyword)
        if (key.isEmpty()) return null
        val text = process(bitmap) ?: return null
        for (block in text.textBlocks) {
            for (line in block.lines) {
                if (!normalize(line.text).contains(key)) continue
                val element = line.elements.firstOrNull { normalize(it.text).contains(key) }
                val r = element?.boundingBox ?: line.boundingBox ?: continue
                return Box(r.left, r.top, r.right, r.bottom)
            }
        }
        return null
    }

    /** 화면 텍스트에 [keywords](정규화된 형태) 중 하나라도 있으면 그 키워드를 돌려준다. */
    suspend fun containsAny(bitmap: Bitmap, keywords: List<String>): String? {
        val text = process(bitmap) ?: return null
        val all = normalize(text.text)
        return keywords.firstOrNull { all.contains(it) }
    }

    fun close() = recognizer.close()

    companion object {
        fun normalize(s: String): String = s.lowercase().filterNot { it.isWhitespace() || it == '\'' || it == '’' }
    }
}
