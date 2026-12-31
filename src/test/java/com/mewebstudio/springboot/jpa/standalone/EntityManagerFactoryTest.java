package com.mewebstudio.springboot.jpa.standalone;

import com.mewebstudio.springboot.jpa.slug.EnableSlug;
import com.mewebstudio.springboot.jpa.slug.SlugOperationException;
import com.mewebstudio.springboot.jpa.slug.SlugRegistry;
import com.mewebstudio.springboot.jpa.standalone.SlugMisconfigurationTest.Correct;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.withSessionFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves which {@link EntityManagerFactory} of the application the library uses, and what it says if it cannot tell.
 * Runs with Spring, but without a database.
 */
@ExtendWith(OutputCaptureExtension.class)
class EntityManagerFactoryTest {
    /**
     * The start of every message.
     */
    private static final String NEEDS = "spring-boot-jpa-slug needs a bean of type "
        + "jakarta.persistence.EntityManagerFactory, but ";

    /**
     * The names of the factories that the library has reached Hibernate through.
     */
    private final List<String> used = new ArrayList<>();

    /**
     * Removes what an enabled library leaves behind.
     */
    @AfterEach
    void unsetProvider() {
        SlugRegistry.setSluggableProvider(null);
    }

    @Test
    @DisplayName("uses the only factory")
    void usesTheOnlyFactory() {
        withSessionFactory(Correct.class, only -> {
            start(Set.of(), Map.of("any", only));
            return null;
        });

        assertThat(used).containsOnly("any");
    }

    @Test
    @DisplayName("uses the primary one of two factories")
    void usesThePrimaryFactory() {
        withTwoFactories((first, second) ->
            start(Set.of("other"), Map.of("entityManagerFactory", first, "other", second)));

        assertThat(used).containsOnly("other");
    }

    @Test
    @DisplayName("uses the one with the usual name if none of two factories is primary")
    void usesTheFactoryWithTheUsualName() {
        withTwoFactories((first, second) ->
            start(Set.of(), ordered("other", first, "entityManagerFactory", second)));

        assertThat(used).containsOnly("entityManagerFactory");
    }

    @Test
    @DisplayName("names the factories if it cannot choose one")
    void namesTheFactoriesIfItCannotChoose() {
        withTwoFactories((first, second) ->
            assertThatThrownBy(() -> start(Set.of(), ordered("second", second, "first", first)))
                .rootCause()
                .isInstanceOf(SlugOperationException.class)
                .hasMessage(NEEDS + "cannot choose one of 2 [first, second]. "
                    + "Mark only the one whose entities get slugs with @Primary"));
    }

    @Test
    @DisplayName("asks for one primary factory if there are two")
    void asksForOnePrimaryFactory() {
        withTwoFactories((first, second) ->
            assertThatThrownBy(() -> start(Set.of("first", "second"), ordered("first", first, "second", second)))
                .rootCause()
                .isInstanceOf(SlugOperationException.class)
                .hasMessage(NEEDS + "cannot choose one of 2. "
                    + "Mark only the one whose entities get slugs with @Primary"));
    }

    @Test
    @DisplayName("names the missing factory, also in what Spring Boot prints")
    void namesTheMissingFactory(CapturedOutput output) {
        String message = NEEDS
            + "there is none. Set up JPA, for example with spring-boot-starter-data-jpa and a data source";
        SpringApplicationBuilder application =
            new SpringApplicationBuilder(SlugOnlyApplication.class).web(WebApplicationType.NONE);

        assertThatThrownBy(() -> application.run().close())
            .rootCause()
            .isInstanceOf(SlugOperationException.class)
            .hasMessage(message);

        assertThat(output).contains("Application run failed", SlugOperationException.class.getName() + ": " + message);
    }

    /**
     * Runs code with two running factories.
     *
     * @param block Receives the factories.
     */
    private static void withTwoFactories(BiConsumer<SessionFactory, SessionFactory> block) {
        withSessionFactory(Correct.class, first -> withSessionFactory(SlugMisconfigurationTest.Parent.class, second -> {
            block.accept(first, second);
            return null;
        }));
    }

    /**
     * Keeps two beans in the order of their registration.
     *
     * @param firstName  The name of the bean that is registered first.
     * @param first      Its factory.
     * @param secondName The name of the other bean.
     * @param second     Its factory.
     * @return The factories by name.
     */
    private static Map<String, SessionFactory> ordered(
        String firstName, SessionFactory first, String secondName, SessionFactory second
    ) {
        Map<String, SessionFactory> factories = new LinkedHashMap<>();
        factories.put(firstName, first);
        factories.put(secondName, second);
        return factories;
    }

    /**
     * Starts an application with the library.
     *
     * @param primary   The names of the primary factories.
     * @param factories The factories by the names of their beans.
     */
    private void start(Set<String> primary, Map<String, SessionFactory> factories) {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(SlugOnlyApplication.class);
            factories.forEach((name, factory) -> context.registerBean(name, EntityManagerFactory.class,
                () -> recording(factory, name), definition -> {
                    definition.setPrimary(primary.contains(name));
                    // The test closes the factory, not the context
                    definition.setDestroyMethodName("");
                }));
            context.refresh();
        }
    }

    /**
     * Wraps a factory so that the test sees whether Hibernate is reached through it.
     *
     * @param factory The factory that does the work.
     * @param name    What to record.
     * @return The wrapper.
     */
    private EntityManagerFactory recording(SessionFactory factory, String name) {
        return (EntityManagerFactory) Proxy.newProxyInstance(factory.getClass().getClassLoader(),
            new Class<?>[]{EntityManagerFactory.class}, (proxy, method, arguments) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == arguments[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> name;
                    };
                }
                if (method.getName().equals("unwrap")) used.add(name);
                try {
                    return method.invoke(factory, arguments);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    /**
     * Enables the library, but leaves JPA to the test.
     */
    @EnableSlug
    static class SlugOnlyApplication {
    }
}
