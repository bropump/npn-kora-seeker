package com.neiropay.seeker;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import static org.junit.Assert.*;

public class LanguageResourcesTest {
    private static final List<String> LANGUAGES = List.of(
        "en", "es", "fr", "zh-Hans", "zh-Hant", "ja", "it", "hi", "pt-BR", "de", "ko");
    private static final Pattern PARAMETER = Pattern.compile("%[0-9]+\\$s");

    private static Map<String,String> strings(String suffix) throws Exception {
        NodeList lines = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new File("res/values" + suffix + "/strings.xml")).getElementsByTagName("string");
        Map<String,String> result = new HashMap<>();
        for (int i = 0; i < lines.getLength(); i++) {
            Element line = (Element)lines.item(i);
            String key = line.getAttribute("name");
            String text = line.getTextContent();
            assertFalse(key, text.isBlank());
            assertNull(key, result.put(key, text));
        }
        return result;
    }

    private static List<String> placeholders(String text) {
        return PARAMETER.matcher(text).results().map(m -> m.group()).sorted().toList();
    }

    @Test public void translatedCatalogsPreserveFormatArgumentsAndPercentages() throws Exception {
        Map<String,String> english = strings("");
        for (String code : LANGUAGES) {
            String folder = switch (code) {
                case "zh-Hans" -> "b+zh+Hans";
                case "zh-Hant" -> "b+zh+Hant";
                case "pt-BR" -> "pt";
                default -> code;
            };
            Map<String,String> messages = code.equals("en") ? english : strings("-" + folder);
            assertEquals(english.keySet(), messages.keySet());
            for (var entry : messages.entrySet()) {
                String original = english.get(entry.getKey());
                assertEquals(entry.getKey(), placeholders(original), placeholders(entry.getValue()));
                if (!placeholders(original).isEmpty()) {
                    String.format(Locale.forLanguageTag(code), entry.getValue(), "1.5", "2");
                }
            }
            String badge = String.format(Locale.forLanguageTag(code), messages.get("ui_markup_format"), "50");
            assertTrue(badge.contains("50") && badge.contains("%"));
        }
    }

    @Test public void androidPickerAndInAppChoicesHaveTheSameLanguages() throws Exception {
        NodeList entries = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new File("res/xml/locales_config.xml")).getElementsByTagName("locale");
        var languages = new ArrayList<String>();
        for (int i = 0; i < entries.getLength(); i++) {
            languages.add(((Element) entries.item(i)).getAttribute("android:name"));
        }
        assertEquals(LANGUAGES, languages);
        String picker = new String(
            java.nio.file.Files.readAllBytes(new File("kotlin/com/neiropay/seeker/LanguagePreference.kt").toPath()),
            java.nio.charset.StandardCharsets.UTF_8);
        for (String code : languages) assertTrue(code, picker.contains("\"" + code + "\" to "));
    }
}
