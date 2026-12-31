package com.mewebstudio.springboot.jpa.slug;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the methods of the interfaces that applications implement. A changed or additional abstract method breaks the
 * implementations that are compiled already.
 */
class PublicContractTest {
    /**
     * Describes the methods of an interface.
     *
     * @param type The interface.
     * @return One line per method, with the types that are in the class file.
     */
    static List<String> methodsOf(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods()).map(PublicContractTest::describe).toList();
    }

    /**
     * Describes one method.
     *
     * @param method The method.
     * @return Whether it is abstract or a default, its return type, its name and its parameter types.
     */
    private static String describe(Method method) {
        return (Modifier.isAbstract(method.getModifiers()) ? "abstract " : "default ")
            + method.getReturnType().getName() + " " + method.getName() + "("
            + Arrays.stream(method.getParameterTypes()).map(Class::getName).collect(Collectors.joining(", ")) + ")";
    }

    @Test
    @DisplayName("the marker interface asks for nothing")
    void theMarkerInterfaceAsksForNothing() {
        assertThat(methodsOf(ISluggable.class)).isEmpty();
    }

    @Test
    @DisplayName("a provider and a generator need one method each")
    void aProviderAndAGeneratorNeedOneMethodEach() {
        assertThat(methodsOf(ISlugGenerator.class))
            .containsExactly("abstract java.lang.String generate(java.lang.String)");
        String sluggable = ISluggable.class.getName();
        assertThat(methodsOf(ISluggableProvider.class)).containsExactlyInAnyOrder(
            "abstract java.lang.String generateSlug(" + sluggable + ", java.lang.String, java.util.Map)",
            "default java.lang.String generateSlug(" + sluggable + ", java.lang.String)"
        );
    }
}
