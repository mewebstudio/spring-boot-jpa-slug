package com.mewebstudio.springboot.jpa.slug;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Proves that {@link SlugUtil} uses the generator that was set, and complains without one.
 */
@DisplayName("SlugUtil Test Suite")
class SlugUtilTest {
    /**
     * Stands in for the generator of the application.
     */
    private final ISlugGenerator slugGenerator = new DefaultSlugGenerator();

    /**
     * Sets the generator again: it belongs to the whole JVM, and one test takes it away.
     */
    @BeforeEach
    void setUp() {
        // Set the generator before each test
        SlugUtil.setGenerator(slugGenerator);
    }

    @Test
    @DisplayName("Test setting a null generator")
    void testSetGenerator_withNullGenerator() {
        // Test that setting a null generator throws an exception
        SlugOperationException exception =
            assertThrows(SlugOperationException.class, () -> SlugUtil.setGenerator(null));

        assertEquals("SlugGenerator cannot be null", exception.getMessage());
    }

    @Test
    @DisplayName("Test getting the generator when none is set")
    void testGetGenerator_whenGeneratorIsNotSet() throws ReflectiveOperationException {
        Field field = SlugUtil.class.getDeclaredField("generator");
        field.setAccessible(true);
        field.set(null, null);

        SlugOperationException exception = assertThrows(SlugOperationException.class, SlugUtil::getGenerator);

        assertEquals("SlugGenerator not set", exception.getMessage());
    }

    @Test
    @DisplayName("Test generating slug with mixed case input")
    void testGenerate_withMixedCaseInput() {
        assertEquals("hello-world", SlugUtil.generate("HeLLo WoRLd"));
    }

    @Test
    @DisplayName("Test generating slug with valid input")
    void testGenerate_withValidInput() {
        // Test that generate method works with valid input
        String input = "Hello World!";
        String expectedSlug = "hello-world";

        String generatedSlug = SlugUtil.generate(input);

        assertNotNull(generatedSlug);
        assertEquals(expectedSlug, generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with null input")
    void testGenerate_withNullInput() {
        // Test that generate method works with null input
        String generatedSlug = SlugUtil.generate(null);

        assertNull(generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with empty input")
    void testGenerate_withEmptyInput() {
        // Test that generate method works with empty input
        String input = "";

        String generatedSlug = SlugUtil.generate(input);

        assertEquals("", generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with input containing special characters")
    void testGenerate_withInputContainingSpecialCharacters() {
        // Test generate with special characters
        String input = "This is a #slug@test!";
        String expectedSlug = "this-is-a-slugtest";  // Adjusted expected slug to reflect special character removal

        String generatedSlug = SlugUtil.generate(input);

        assertNotNull(generatedSlug);
        assertEquals(expectedSlug, generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with input containing spaces")
    void testGenerate_withInputContainingSpaces() {
        // Test generate with input containing multiple spaces
        String input = "This   is   a   test";

        String generatedSlug = SlugUtil.generate(input);

        assertNotNull(generatedSlug);
        assertEquals("this-is-a-test", generatedSlug);
    }
}
