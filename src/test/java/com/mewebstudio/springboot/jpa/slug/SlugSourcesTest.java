package com.mewebstudio.springboot.jpa.slug;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves which declaration of a slug source counts, on plain objects without Spring and without a database.
 */
class SlugSourcesTest {
    /**
     * Annotates a property.
     */
    private static class Plain {
        /**
         * The annotated property.
         */
        @SlugSource
        private final String title = "Title";
    }

    /**
     * Annotates a property that its subclasses inherit.
     */
    private abstract static class Base {
        /**
         * The annotated property.
         */
        @SlugSource
        private final String name = "Name";

        /**
         * Reads the name, so that a path can name it.
         *
         * @return The name.
         */
        public String getName() {
            return name;
        }
    }

    /**
     * Relies on the annotation of its superclass.
     */
    private static class Inheriting extends Base {
    }

    /**
     * Names the properties on the class, next to annotated ones.
     */
    @SlugSource(fields = {"title", "name"}, separator = " by ")
    private static class OnClass extends Base {
        /**
         * Annotated, but the names on the class take priority.
         */
        @SlugSource
        private final String title = "Title";
    }

    /**
     * Has the annotation on the class, but names nothing there.
     */
    @SlugSource
    private static class NoNames {
        /**
         * The annotated property.
         */
        @SlugSource
        private final String title = "Title";
    }

    @Test
    @DisplayName("uses an annotated property")
    void usesAnAnnotatedProperty() {
        Plain source = new Plain();

        assertThat(SlugListener.findSlugFieldValue(source)).isEqualTo(source.title);
    }

    @Test
    @DisplayName("uses an annotated property of a superclass")
    void usesAnAnnotatedPropertyOfASuperclass() {
        Inheriting source = new Inheriting();

        assertThat(SlugListener.findSlugFieldValue(source)).isEqualTo(source.getName());
    }

    @Test
    @DisplayName("prefers the names on the class")
    void prefersTheNamesOnTheClass() {
        OnClass source = new OnClass();

        assertThat(SlugListener.findSlugFieldValue(source)).isEqualTo(source.title + " by " + ((Base) source).name);
    }

    @Test
    @DisplayName("falls back to the annotated property if the class names none")
    void fallsBackToTheAnnotatedPropertyIfTheClassNamesNone() {
        NoNames source = new NoNames();

        assertThat(SlugListener.findSlugFieldValue(source)).isEqualTo(source.title);
    }
}
