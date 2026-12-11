package ar.milo.finanzas.automation

import ar.milo.finanzas.parseCents
import java.text.Normalizer
import java.time.Instant
import java.util.Locale

data class AuthorizedFinancialMessage(
    val packageName: String,
    val title: String,
    val body: String,
    val receivedAt: Instant
)

enum class FinancialSignal(val label: String) {
    CREDIT("Ingreso"), PAYMENT("Pago"), SALARY("Sueldo"), TOP_UP("Recarga"),
    TRANSFER_OUT("Transferencia enviada"), TRANSFER_IN("Transferencia recibida")
}

data class FinancialCandidate(
    val signal: FinancialSignal,
    val cents: Long,
    val reference: String?,
    val sharedTransferReference: String?,
    val exact: Boolean
)

sealed interface ParseResult {
    data object Ignored : ParseResult
    data class Recognized(val candidate: FinancialCandidate) : ParseResult
    data class Review(val candidate: FinancialCandidate?, val reason: String) : ParseResult
}

fun interface FinancialParser {
    fun parse(message: AuthorizedFinancialMessage): ParseResult
}

data class RecognitionRules(
    val payments: String = "",
    val income: String = "",
    val outgoing: String = "",
    val incoming: String = "",
    val recharge: String = "",
    val salary: String = ""
) {
    fun forSignal(signal: FinancialSignal): String = when (signal) {
        FinancialSignal.PAYMENT -> payments
        FinancialSignal.CREDIT -> income
        FinancialSignal.TRANSFER_OUT -> outgoing
        FinancialSignal.TRANSFER_IN -> incoming
        FinancialSignal.TOP_UP -> recharge
        FinancialSignal.SALARY -> salary
    }
}

internal fun normalized(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(diacritics, "").replace(horizontalSpace, " ").trim()

private val diacritics = Regex("\\p{M}+")
private val horizontalSpace = Regex("[\\p{Zs}\\t]+")

private val sensitive = Regex(
    """\b(?:otp|cvv|cvc|pin|token|contrasena|password|credenciales?|credentials?|clave|codigos?|codes?|verificacion|autenticacion|verification|authentication|passcode|security|seguridad|acceso|login)\b|one.time|(?:\d[ -]?){12}\d"""
)

internal fun hasSensitiveContent(text: String): Boolean = sensitive.containsMatchIn(normalized(text))

private val irrelevant = Regex(
    """\b(?:promocion|descuento|cashback|ahorra|cuotas|oferta|prestamo|recordatorio|resumen|vencimiento|rechazad[ao]|fallid[ao]|pendiente|solicitad[ao]|programad[ao]|reversad[ao]|anulad[ao]|devuelt[ao]|devolucion|cancelad[ao]|reintegro|comision|impuesto|estimad[ao]|rechazamos|intento|si queres|proximamente|vence|vencera|se acreditara|se debitara)\b|\bno (?:se|pudimos|recibiste|enviaste|realizaste|pagaste)\b"""
)
private val otherCurrency = Regex("""\b(?:usd|usdt|dolares?|eur|euros?|brl|btc|gbp)\b|u\s*\$\s*s|us\s*\$|[€£]""")
private val money = Regex(
    """(?<![\w$])(?:ars(?:\s*\$)?|\$)\s*([0-9]+(?:[.,][0-9]+)*)(?![0-9.,])"""
)
private val reference = Regex("""\b(?:id|referencia|comprobante)[ ]*(?:de (transferencia|operacion))?[ ]*[:#][ ]*([a-z0-9][a-z0-9-]{5,39})(?![a-z0-9-])""")

private val defaultPhrases = mapOf(
    FinancialSignal.PAYMENT to listOf("pago realizado", "pago aprobado", "pagaste", "compra aprobada", "compra realizada"),
    FinancialSignal.CREDIT to listOf("ingreso acreditado", "dinero recibido", "recibiste dinero", "deposito acreditado"),
    FinancialSignal.TRANSFER_OUT to listOf("transferencia enviada", "enviaste una transferencia", "transferiste"),
    FinancialSignal.TRANSFER_IN to listOf("transferencia recibida", "recibiste una transferencia"),
    FinancialSignal.TOP_UP to listOf("recarga acreditada", "recarga recibida", "carga de saldo acreditada"),
    FinancialSignal.SALARY to listOf("sueldo acreditado", "acreditacion de sueldo", "haberes acreditados")
)

private fun containsPhrase(text: String, phrase: String): Boolean =
    Regex("(?<![\\p{L}\\d])" + Regex.escape(phrase) + "(?![\\p{L}\\d])").containsMatchIn(text)

/** Recognizes generic, explicit wording. The catalog profiles remain experimental. */
class GenericFinancialParser(
    private val rules: RecognitionRules = RecognitionRules(),
    private val issuerLabels: Set<String> = emptySet()
) : FinancialParser {
    override fun parse(message: AuthorizedFinancialMessage): ParseResult {
        if (message.title.length > 2_048 || message.body.length > 4_096) return ParseResult.Ignored
        val title = normalized(message.title)
        val body = normalized(message.body)
        val text = if (title == body) body else "$title\n$body"
        if (hasSensitiveContent(text) || irrelevant.containsMatchIn(text) || otherCurrency.containsMatchIn(text)) {
            return ParseResult.Ignored
        }

        val standard = defaultPhrases.filterValues { phrases -> phrases.any { containsPhrase(text, it) } }.keys
        val custom = FinancialSignal.entries.filter { signal ->
            rules.forSignal(signal).lineSequence().map(::normalized).filter { it.length >= 4 }
                .any { containsPhrase(text, it) }
        }
        val signals = (standard + custom).toSet()
        if (signals.isEmpty()) return ParseResult.Ignored

        val amountMatches = money.findAll(text).toList()
        val amounts = amountMatches.map { parseCents(it.groupValues[1])?.takeIf { cents -> cents > 0 } }
        if (amounts.isEmpty() || null in amounts || amounts.distinct().size != 1) {
            return ParseResult.Review(null, "El importe es ambiguo o falta el símbolo de pesos.")
        }
        if (signals.size != 1) return ParseResult.Review(null, "Hay señales de más de un tipo de movimiento.")

        val references = reference.findAll(text).map { it.groupValues[1] to it.groupValues[2] }
            .distinct().toList()
        val ref = references.map { it.second }.distinct().singleOrNull()
        val shared = ref?.takeIf { references.any { (scope, _) -> scope == "transferencia" } }
        val signal = signals.single()
        val explicit = amountMatches.size == 1 && references.size == 1 &&
            defaultPhrases.getValue(signal).any { phrase ->
                val allowed = setOf("", phrase, "$phrase por", "$phrase de", "importe", "monto")
                text.lineSequence().all { line ->
                    val remaining = money.replace(reference.replace(line, ""), "").trim(' ', ':', '.', '!', '·')
                    remaining in allowed || line.trim() in issuerLabels
                }
            }
        val contradictoryReference = shared != null &&
            signal in setOf(FinancialSignal.PAYMENT, FinancialSignal.CREDIT, FinancialSignal.SALARY)
        val candidate = FinancialCandidate(signal, amounts.first()!!, ref, shared, explicit && !contradictoryReference)
        if (contradictoryReference) return ParseResult.Review(candidate, "La referencia indica una posible transferencia.")
        return if (candidate.exact) ParseResult.Recognized(candidate)
        else ParseResult.Review(candidate, "La notificación necesita confirmación.")
    }
}

