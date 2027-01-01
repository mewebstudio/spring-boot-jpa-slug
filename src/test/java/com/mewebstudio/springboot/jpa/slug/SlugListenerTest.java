package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.EditionFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Proves which values can be part of a slug, and what happens to the others. Runs without Spring and without a
 * database.
 */
@DisplayName("SlugListener Test Suite")
class SlugListenerTest {
    /**
     * Holds one value behind a getter.
     *
     * @param value The value.
     */
    record Source(Object value) {
        /**
         * Reads the value the way a path does.
         *
         * @return The value.
         */
        public Object getValue() {
            return value;
        }
    }

    /**
     * Reads a value the way the library reads a slug source.
     *
     * @param value The value.
     * @return Its text, or null if it cannot be part of a slug.
     */
    private static String textOf(Object value) {
        Source source = new Source(value);
        assertSame(value, source.getValue(), "what the path is expected to read");
        return SlugListener.resolveFieldByPath(source, "value");
    }

    @Test
    @DisplayName("Should convert simple values to text")
    void testResolveFieldByPath_withSimpleValues() {
        UUID uuid = UUID.randomUUID();

        assertEquals("text", textOf("text"));
        assertEquals("42", textOf(42L));
        assertEquals("1000", textOf(new BigDecimal("1E+3")));
        assertEquals("true", textOf(true));
        assertEquals("EBOOK", textOf(EditionFormat.EBOOK));
        assertEquals("2026-01-31", textOf(LocalDate.of(2026, 1, 31)));
        assertEquals(uuid.toString(), textOf(uuid));
    }

    @Test
    @DisplayName("Should skip null and values without a text form")
    void testResolveFieldByPath_withUnsupportedValues() {
        assertNull(textOf(null));
        assertNull(textOf(List.of("a", "b")));
        assertNull(textOf(new Category("Tech")));
    }

    @Test
    @DisplayName("Should fail for an unknown property")
    void testResolveFieldByPath_withUnknownProperty() {
        assertThrows(SlugOperationException.class,
            () -> SlugListener.resolveFieldByPath(new Source(1), "missing"));
    }
}
