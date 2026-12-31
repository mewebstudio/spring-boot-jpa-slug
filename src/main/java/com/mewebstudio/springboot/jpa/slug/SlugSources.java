package com.mewebstudio.springboot.jpa.slug;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the slugs of an entity type are built from. The {@code paths} of the class take priority over the
 * {@code fields}. Nothing else in the library reads the source annotations.
 *
 * @param paths     The names of properties and the paths into related entities that the class lists.
 * @param separator Put between the values of the {@code paths}.
 * @param fields    The fields that are annotated themselves, those of the class before those of its superclasses.
 * @param isLegacy  Whether the sources are declared with the annotation that {@link SlugSource} replaces.
 */
record SlugSources(List<String> paths, String separator, List<Field> fields, boolean isLegacy) {
    /**
     * What one annotation declares, whichever of the two it is.
     *
     * @param fields    The listed names and paths.
     * @param separator The separator between their values.
     */
    private record Declaration(List<String> fields, String separator) {
    }

    /**
     * Reads the sources of a class: the annotation of the class itself, and those of all fields, inherited ones
     * included.
     *
     * @param type The entity class.
     * @return Its sources.
     * @throws SlugOperationException if the class mixes {@link SlugSource} with the annotation that it replaces.
     */
    static SlugSources of(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        Class<?> declaring = type;
        do {
            fields.addAll(List.of(declaring.getDeclaredFields()));
            declaring = declaring.getSuperclass();
        } while (declaring != null);
        List<AnnotatedElement> elements = new ArrayList<>();
        elements.add(type);
        elements.addAll(fields);

        Map<AnnotatedElement, Declaration> current = new LinkedHashMap<>();
        Map<AnnotatedElement, Declaration> legacy = new LinkedHashMap<>();
        for (AnnotatedElement element : elements) {
            Declaration source = source(element);
            if (source != null) current.put(element, source);
            Declaration former = legacySource(element);
            if (former != null) legacy.put(element, former);
        }
        if (!current.isEmpty() && !legacy.isEmpty()) {
            throw new SlugOperationException(
                type.getName() + " uses both @SlugSource and the deprecated @SlugField: keep only @SlugSource");
        }

        Map<AnnotatedElement, Declaration> sources = current.isEmpty() ? legacy : current;
        Declaration onClass = sources.get(type);
        return new SlugSources(
            onClass == null ? List.of() : onClass.fields(),
            onClass == null ? "" : onClass.separator(),
            fields.stream().filter(sources::containsKey).toList(),
            !legacy.isEmpty()
        );
    }

    /**
     * Tells whether the type declares no source at all.
     *
     * @return True if there is neither a path nor an annotated field.
     */
    boolean isEmpty() {
        return paths.isEmpty() && fields.isEmpty();
    }

    /**
     * Reads the annotation of a class or field.
     *
     * @param element The class or field.
     * @return What it declares, or null if it is not annotated.
     */
    private static Declaration source(AnnotatedElement element) {
        SlugSource annotation = element.getAnnotation(SlugSource.class);
        return annotation == null ? null : new Declaration(List.of(annotation.fields()), annotation.separator());
    }

    /**
     * Reads the former annotation of a class or field, which means the same as {@link SlugSource}. This is its only
     * use; it goes when the annotation is removed in 1.0.0.
     *
     * @param element The class or field.
     * @return What it declares, or null if it is not annotated.
     */
    @SuppressWarnings("removal")
    private static Declaration legacySource(AnnotatedElement element) {
        SlugField annotation = element.getAnnotation(SlugField.class);
        return annotation == null ? null : new Declaration(List.of(annotation.fields()), annotation.separator());
    }
}
