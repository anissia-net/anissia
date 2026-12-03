package anissia.search.semantic

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.springframework.ai.document.Document
import org.springframework.ai.embedding.Embedding
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.ai.embedding.EmbeddingRequest
import org.springframework.ai.embedding.EmbeddingResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.sqrt

@Component
@ConditionalOnProperty(name = ["anissia.search.semantic.enabled"], havingValue = "true")
class WikiEmbedding(
    @Value("\${anissia.search.semantic.embedding-dir:}") directory: String,
    @Value("\${anissia.search.semantic.embedding-threads:2}") threads: Int,
) : EmbeddingModel, AutoCloseable {
    val version = "multilingual-e5-small-int8-761b726-v1"
    private val lock = ReentrantLock(true)
    private val tokenizer: HuggingFaceTokenizer
    private val environment: OrtEnvironment
    private val session: OrtSession
    private val usesTokenTypes: Boolean

    init {
        require(directory.isNotBlank()) { "의미 검색 모델 경로를 설정해 주세요." }
        require(threads in 1..4) { "의미 검색 임베딩 스레드는 1~4개로 설정해 주세요." }
        val root = Path.of(directory).toAbsolutePath()
        val model = verify(root.resolve("model_int8.onnx"), MODEL_HASH)
        val tokenizerFile = verify(root.resolve("tokenizer.json"), TOKENIZER_HASH)

        System.setProperty("ai.djl.offline", "true")
        System.setProperty("OPT_OUT_TRACKING", "true")
        tokenizer = HuggingFaceTokenizer.newInstance(tokenizerFile, mapOf("truncation" to "false", "padding" to "false"))
        try {
            environment = OrtEnvironment.getEnvironment()
            session = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(threads)
                options.setInterOpNumThreads(1)
                options.addConfigEntry("session.intra_op.allow_spinning", "0")
                options.addConfigEntry("session.inter_op.allow_spinning", "0")
                environment.createSession(model.toString(), options)
            }
            try {
                val inputs = session.inputNames
                usesTokenTypes = "token_type_ids" in inputs
                val requiredInputs = setOf("input_ids", "attention_mask")
                check(inputs.containsAll(requiredInputs) && inputs.all { it in requiredInputs || it == "token_type_ids" }) {
                    "지원하지 않는 ONNX 모델 입력입니다."
                }
                check(OUTPUT in session.outputNames) { "ONNX 모델에 $OUTPUT 출력이 없습니다." }
            } catch (failure: Throwable) {
                session.close()
                throw failure
            }
        } catch (failure: Throwable) {
            tokenizer.close()
            throw failure
        }
    }

    override fun dimensions() = DIMENSIONS

    fun tokenCount(text: String): Int = lock.withLock { tokenizer.encode(text).ids.size }

    fun query(text: String): FloatArray = embed("query: $text")

    fun passages(texts: List<String>): List<FloatArray> =
        if (texts.isEmpty()) emptyList() else embed(texts.map { "passage: $it" })

    override fun embed(document: Document): FloatArray = embed("passage: ${document.text.orEmpty()}")

    override fun call(request: EmbeddingRequest): EmbeddingResponse = EmbeddingResponse(
        request.instructions.mapIndexed { index, text -> Embedding(infer(text), index) },
    )

    private fun infer(text: String): FloatArray = lock.withLock {
        val encoding = tokenizer.encode(text)
        val ids = encoding.ids.truncated()
        val mask = encoding.attentionMask.truncated()
        val types = encoding.typeIds.truncated()
        OnnxTensor.createTensor(environment, arrayOf(ids)).use { inputIds ->
            OnnxTensor.createTensor(environment, arrayOf(mask)).use { attentionMask ->
                val inputs = mapOf("input_ids" to inputIds, "attention_mask" to attentionMask)
                if (usesTokenTypes) {
                    OnnxTensor.createTensor(environment, arrayOf(types)).use { tokenTypes ->
                        pooled(inputs + ("token_type_ids" to tokenTypes), mask)
                    }
                } else {
                    pooled(inputs, mask)
                }
            }
        }
    }

    private fun pooled(inputs: Map<String, OnnxTensor>, mask: LongArray): FloatArray =
        session.run(inputs, setOf(OUTPUT)).use { output ->
            val tensor = output[OUTPUT].orElseThrow() as OnnxTensor
            val states = tensor.floatBuffer
            check(states.remaining() == mask.size * DIMENSIONS) { "ONNX 임베딩 출력 크기가 일치하지 않습니다." }
            val sum = FloatArray(DIMENSIONS)
            for (position in mask.indices) {
                for (dimension in sum.indices) {
                    val value = states.get()
                    if (mask[position] != 0L) sum[dimension] += value
                }
            }
            val norm = sqrt(sum.sumOf { it.toDouble() * it.toDouble() })
            check(norm.isFinite() && norm > 0) { "ONNX 임베딩 출력이 유효하지 않습니다." }
            for (dimension in sum.indices) sum[dimension] = (sum[dimension] / norm).toFloat()
            sum
        }

    private fun LongArray.truncated(): LongArray = if (size <= MAX_TOKENS) this else
        copyOf(MAX_TOKENS).also { it[MAX_TOKENS - 1] = last() }

    override fun close() = lock.withLock {
        try {
            session.close()
        } finally {
            tokenizer.close()
        }
    }

    private fun verify(path: Path, expectedHash: String): Path {
        require(Files.isRegularFile(path)) { "의미 검색 모델 파일을 찾을 수 없습니다: $path" }
        val sha256 = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(path), sha256).use { input ->
            input.transferTo(OutputStream.nullOutputStream())
        }
        require(HexFormat.of().formatHex(sha256.digest()) == expectedHash) { "의미 검색 모델 체크섬이 일치하지 않습니다: $path" }
        return path
    }

    companion object {
        const val DIMENSIONS = 384
        private const val MAX_TOKENS = 512
        private const val OUTPUT = "last_hidden_state"
        private const val MODEL_HASH = "4d24e2bc01a447951524466ef533e52944bf48509e6552810bcee1a2711cb02c"
        private const val TOKENIZER_HASH = "0b44a9d7b51c3c62626640cda0e2c2f70fdacdc25bbbd68038369d14ebdf4c39"
    }
}
