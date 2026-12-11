package ar.milo.finanzas

import ar.milo.finanzas.automation.*
import java.time.Instant
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class FinancialParserTest {
    @Test fun detectionFingerprintsStayCompatibleWithStoredKeys() {
        assertEquals("8c9262e80c7ec7fe989b3bc5a21f85d1048d7283ea8f21d09230b8de078ff554",
            fingerprint("fixture.", "ARS$"))
    }
    @Test fun explicitPesosAndReference() {
        val candidate = recognized("Pago realizado", "ARS 12.345,67\nReferencia: artificial-123")
        assertEquals(1_234_567L, candidate.cents)
        assertEquals(FinancialSignal.PAYMENT, candidate.signal)
        assertNull(candidate.sharedTransferReference)
    }

    @Test fun directionsAndTransfers() {
        val body = "Importe: $ 1.000,50\nID de transferencia: ejemplo-981"
        assertEquals(FinancialSignal.TRANSFER_OUT, recognized("Transferencia enviada", body).signal)
        assertEquals(FinancialSignal.TRANSFER_IN, recognized("Transferencia recibida", body).signal)
        assertEquals("ejemplo-981", recognized("Carga de saldo acreditada", body).sharedTransferReference)
        val operation = body.replace("ID de transferencia", "ID de operación")
        assertEquals(FinancialSignal.SALARY, recognized("Haberes acreditados", operation).signal)
        assertEquals(FinancialSignal.CREDIT, recognized("Ingreso acreditado", operation).signal)
        assertTrue(parse("Ingreso acreditado", body) is ParseResult.Review)
    }

    @Test fun discardsSensitiveIrrelevantAndOtherCurrencies() {
        for (text in listOf(
            "Tu código de seguridad es 123456", "Token de acceso: 335116", "Your code is 112233",
            "Tarjeta 4123 4567 8910 1112", "Contraseña temporal", "Promoción: 10% de descuento",
            "Pago rechazado $ 1.000,00", "USD 10,00", "US$ 4,20", "No se pudo registrar"
        )) {
            assertEquals(text, ParseResult.Ignored, parse("Pago realizado", text))
        }
        assertEquals(ParseResult.Ignored, parse("Hola", "Tu tarjeta está disponible"))
    }

    @Test fun requiresReviewForCustomAmbiguousOrNonExactSignals() {
        assertTrue(parse("Pago realizado", "ARS 12.345,67") is ParseResult.Review)
        assertNull((parse("Pago realizado", "ARS 12,20 y ARS 15,40") as ParseResult.Review).candidate)
        assertTrue(parse("Pago realizado", "ARS 10.00\nReferencia: ficticio-300") is ParseResult.Review)
        assertTrue(parse("Ejemplo de pago realizado", "ARS 10,00\nReferencia: ficticio-301") is ParseResult.Review)
        assertTrue(parse("Pago realizado", "-$10,00\nReferencia: ficticio-302") is ParseResult.Review)
        assertTrue(parse("Pago realizado", "Ingreso acreditado ARS 500,00") is ParseResult.Review)
        val result = parse("Operación liquidada", "ARS 50,10\nReferencia: ficticio-303",
            RecognitionRules(income = "Operación liquidada"))
        assertEquals(FinancialSignal.CREDIT, (result as ParseResult.Review).candidate?.signal)
    }

    @Test fun ownTransfersDoNotAffectMonthlyTotals() {
        val month = YearMonth.of(2026, 12)
        val day = month.atDay(9)
        val debit = LedgerAmount(day.toEpochDay(), Kind.TRANSFER_OUT, 1_500L)
        val credit = LedgerAmount(day.toEpochDay(), Kind.TRANSFER_IN, 1_500L)
        assertEquals(0L, monthlyTotals(month, listOf(debit, credit)).balance)
        assertEquals(500L, availableAt(listOf(2_000L), listOf(debit), day))
        assertEquals(1_500L, availableAt(listOf(0L), listOf(credit), day))
        assertEquals(2_000L, availableAt(listOf(2_000L, 0L), listOf(debit, credit), day))
    }

    @Test fun catalogRegistrationIsIndependentOfLabelsAndDiacritics() {
        assertEquals("uala", ProviderCatalog.fromLabel("  UALA ")?.key)
        assertNotNull(ProviderCatalog.fromLabel("BBVA Argentina"))
        assertNotNull(ProviderCatalog.fromLabel("MODO"))
        assertNull(ProviderCatalog.fromLabel("Aplicación de pruebas"))
    }

    @Test fun experimentalProfileAcceptsOnlyItsOwnOptionalIssuerLabel() {
        val message = AuthorizedFinancialMessage("fixture", "Ualá",
            "Pago realizado\nARS 30,00\nReferencia: ficticio-123", Instant.EPOCH)
        assertTrue(ProviderCatalog.parser("uala", RecognitionRules()).parse(message) is ParseResult.Recognized)
        assertTrue(ProviderCatalog.parser("bbva", RecognitionRules()).parse(message) is ParseResult.Review)
        assertTrue(GenericFinancialParser().parse(message) is ParseResult.Review)
    }

    private fun recognized(title: String, body: String) = (parse(title, body) as ParseResult.Recognized).candidate
    private fun parse(title: String, body: String, rules: RecognitionRules = RecognitionRules()) =
        GenericFinancialParser(rules).parse(AuthorizedFinancialMessage("ar.example.test", title, body, Instant.EPOCH))
}
