package com.shifttracker.app.format

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** A wrong placeholder in a translation would only crash the app for people who use that language. */
class TranslationTest {
    private val english = texts("values")
    private val german = texts("values-de")
    private val placeholder = Regex("%(?:\\d+\\$)?[a-zA-Z]|%%")

    /** The same in both languages. */
    private val names = setOf(
        "app_name", "format_pdf", "format_excel", "format_csv", "format_json", "ok", "radius",
        "version", "widget", "workplace_name",
    )

    @Test
    fun `every text is translated and no other`() {
        assertThat(german.keys).containsExactlyElementsIn(english.keys)
        val same = english.filter { (key, text) ->
            text == german[key] && text.replace(placeholder, "").any(Char::isLetter)
        }
        assertThat(same.keys - names - "meters").isEmpty()
    }

    @Test
    fun `translations use the same placeholders`() {
        for ((key, text) in english) {
            assertWithMessage(key).that(placeholders(german.getValue(key))).isEqualTo(placeholders(text))
        }
    }

    @Test
    fun `quotes are escaped`() {
        for ((key, text) in german) {
            assertWithMessage(key).that(Regex("(?<!\\\\)['\"]").containsMatchIn(text)).isFalse()
        }
    }

    @Test
    fun `another language keeps the region of the phone`() {
        val german = AppLanguage.inRegion("de", Locale.forLanguageTag("hi-Latn-IN-u-fw-mon"))
        assertThat(german.toLanguageTag()).isEqualTo("de-IN-u-fw-mon")
        assertThat(AppLanguage.GERMAN.ownName).isEqualTo("Deutsch")
        assertThat(AppLanguage.ENGLISH.ownName).isEqualTo("English")
    }

    private fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.toSet()

    private fun texts(folder: String): Map<String, String> {
        val file = File("src/main/res/$folder/strings.xml")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        return buildMap {
            for (element in root.elements()) {
                if (element.getAttribute("translatable") == "false") continue
                val name = element.getAttribute("name")
                if (element.tagName == "string") put(name, element.textContent)
                else element.elements().forEach { put("$name/${it.getAttribute("quantity")}", it.textContent) }
            }
        }
    }

    private fun Element.elements(): List<Element> =
        List(childNodes.length) { childNodes.item(it) }.filterIsInstance<Element>()
}
