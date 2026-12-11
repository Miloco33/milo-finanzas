package ar.milo.finanzas.automation

data class ProviderProfile(val key: String, val label: String, val aliases: Set<String>) {
    // Each institution has an independent slot for a verified parser. With no fixtures from
    // the provider, the experimental profile uses generic Spanish wording.
    fun parser(rules: RecognitionRules): FinancialParser = ExperimentalProviderParser(this, rules)
}

private class ExperimentalProviderParser(
    private val provider: ProviderProfile,
    rules: RecognitionRules
) : FinancialParser {
    private val generic = GenericFinancialParser(rules, provider.aliases)

    override fun parse(message: AuthorizedFinancialMessage): ParseResult {
        val result = generic.parse(message)
        // Shared wording alone never establishes a bank-specific format.
        return when (result) {
            is ParseResult.Review -> result.copy(reason = "${provider.label} · ${result.reason}")
            else -> result
        }
    }
}

object ProviderCatalog {
    private fun provider(key: String, name: String, vararg aliases: String) =
        ProviderProfile(key, name, (listOf(name) + aliases).map(::normalized).toSet())

    val profiles = listOf(
        provider("bna", "BNA+", "BNA +", "Banco Nación"),
        provider("mercado_pago", "Mercado Pago", "Mercado Pago: cuenta digital"),
        provider("naranja_x", "Naranja X"),
        provider("banco_provincia", "Banco Provincia", "BIP Móvil", "BIP"),
        provider("cuenta_dni", "Cuenta DNI"),
        provider("uala", "Ualá"),
        provider("galicia", "Galicia", "Banco Galicia"),
        provider("santander", "Santander", "Santander Argentina"),
        provider("bbva", "BBVA", "BBVA Argentina", "BBVA AR"),
        provider("brubank", "Brubank"),
        provider("personal_pay", "Personal Pay"),
        provider("modo", "MODO"),
        provider("icbc", "ICBC", "ICBC Mobile Banking"),
        provider("macro", "Banco Macro", "Macro"),
        provider("prex", "Prex", "Prex Argentina"),
        provider("reba", "Reba")
    )
    fun fromLabel(label: String) = profiles.firstOrNull { normalized(label) in it.aliases }
    fun parser(key: String?, rules: RecognitionRules): FinancialParser =
        profiles.firstOrNull { it.key == key }?.parser(rules) ?: GenericFinancialParser(rules)
}
