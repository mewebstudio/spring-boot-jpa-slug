package com.mewebstudio.springboot.jpa.slug;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Proves what {@link DefaultSlugGenerator} makes of a text. Runs without Spring and without a database.
 */
@DisplayName("DefaultSlugGenerator Test Suite")
class DefaultSlugGeneratorTest {
    /**
     * The generator under test.
     */
    private final ISlugGenerator slugGenerator = new DefaultSlugGenerator();

    @Test
    @DisplayName("Test generating slug with valid input")
    void testGenerate_withValidInput() {
        // Test with valid input
        String input = "Hello World! This is a test.";
        String expectedSlug = "hello-world-this-is-a-test";

        String generatedSlug = slugGenerator.generate(input);

        assertNotNull(generatedSlug);
        assertEquals(expectedSlug, generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with null input")
    void testGenerate_withNullInput() {
        // Test with null input
        String generatedSlug = slugGenerator.generate(null);

        assertNull(generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with empty input")
    void testGenerate_withEmptyInput() {
        // Test with empty input
        String input = "";

        String generatedSlug = slugGenerator.generate(input);

        assertEquals("", generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with input containing special characters")
    void testGenerate_withInputContainingSpecialCharacters() {
        // Test with input containing special characters
        String input = "This is #1! @Slug-test.";
        String expectedSlug = "this-is-1-slug-test";

        String generatedSlug = slugGenerator.generate(input);

        assertNotNull(generatedSlug);
        assertEquals(expectedSlug, generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with input containing multiple spaces")
    void testGenerate_withInputContainingMultipleSpaces() {
        // Test with input containing multiple spaces
        String input = "This   is  a   test";

        String generatedSlug = slugGenerator.generate(input);

        assertNotNull(generatedSlug);
        assertEquals("this-is-a-test", generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with input containing multiple hyphens")
    void testGenerate_withInputContainingMultipleHyphens() {
        // Test with input containing multiple hyphens
        String input = "This---is---a----test";

        String generatedSlug = slugGenerator.generate(input);

        assertNotNull(generatedSlug);
        assertEquals("this-is-a-test", generatedSlug);
    }

    @Test
    @DisplayName("Test generating slug with punctuation between words")
    void testGenerate_withPunctuationBetweenWords() {
        assertEquals("test-123-with-special-characters",
            slugGenerator.generate("Test @123! with# special$ characters%."));
    }

    @Test
    @DisplayName("Test generating slug with mixed spaces and hyphens")
    void testGenerate_withMultipleSpacesAndHyphens() {
        assertEquals("hello-world-this-is-a-test", slugGenerator.generate("Hello   World---This is   a test"));
    }

    @Test
    @DisplayName("Test generating slug with only spaces")
    void testGenerate_withOnlySpaces() {
        assertEquals("-", slugGenerator.generate("   "));
    }
}
