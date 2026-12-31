package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import org.hibernate.bytecode.enhance.spi.DefaultEnhancementContext;
import org.hibernate.bytecode.internal.bytebuddy.BytecodeProviderImpl;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Objects;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.withSessionFactory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that a generated slug is written even if the entity has enhanced bytecode: it then tells Hibernate itself what
 * has changed. Runs without Spring and without a database.
 */
class EnhancedEntityTest {
    /**
     * Loads {@link Tracked} the way Hibernate's build plugins and load-time weaving change it.
     */
    private static final class EnhancingClassLoader extends ClassLoader {
        /**
         * Creates a loader that leaves all other classes to the one of {@link Tracked}.
         */
        private EnhancingClassLoader() {
            super(Tracked.class.getClassLoader());
        }

        /**
         * Loads the entity itself, and leaves every other class to the parent.
         *
         * @param name    The name of the class.
         * @param resolve Whether to link the class.
         * @return The class.
         * @throws ClassNotFoundException if the parent cannot find the class.
         */
        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.equals(Tracked.class.getName())) return super.loadClass(name, resolve);
            Class<?> loaded = findLoadedClass(name);
            return loaded == null ? enhance(name) : loaded;
        }

        /**
         * Adds the change tracking to a class.
         *
         * @param name The name of the class.
         * @return The changed class.
         */
        private Class<?> enhance(String name) {
            try (InputStream original = Objects.requireNonNull(
                getResourceAsStream(name.replace('.', '/') + ".class"))) {
                byte[] enhanced = Objects.requireNonNull(new BytecodeProviderImpl()
                    .getEnhancer(new DefaultEnhancementContext())).enhance(name, original.readAllBytes());
                return defineClass(name, enhanced, 0, enhanced.length);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Test
    @DisplayName("a generated slug counts as a change")
    void aGeneratedSlugCountsAsAChange() throws ReflectiveOperationException {
        Class<?> tracked = new EnhancingClassLoader().loadClass(Tracked.class.getName());

        String[] changed = withSessionFactory(tracked, factory -> {
            Object instance = instantiate(factory.getMetamodel().getEntities().iterator().next().getJavaType());
            assertThat(instance).isInstanceOf(SelfDirtinessTracker.class);

            SlugMappings.of(factory).setSlug((ISluggable) instance, "hello-world");

            return ((SelfDirtinessTracker) instance).$$_hibernate_getDirtyAttributes();
        });

        assertThat(changed).containsExactly("permalink");
    }

    /**
     * Creates an instance with the constructor that Hibernate uses.
     *
     * @param type The entity class.
     * @return The instance.
     */
    private static Object instantiate(Class<?> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}

/**
 * An ordinary entity. {@link EnhancedEntityTest} adds the change tracking.
 */
@Entity
@EntityListeners(SlugListener.class)
class Tracked implements ISluggable {
    /**
     * Assigned by the application.
     */
    @Id
    private String id;

    /**
     * The slug.
     */
    @Slug
    private String permalink;

    /**
     * For Hibernate.
     */
    protected Tracked() {
    }

    /**
     * Reads the identifier.
     *
     * @return The identifier.
     */
    public String getId() {
        return id;
    }

    /**
     * Reads the permalink.
     *
     * @return The permalink.
     */
    public String getPermalink() {
        return permalink;
    }

    /**
     * Changes the permalink.
     *
     * @param permalink The new value.
     */
    public void setPermalink(String permalink) {
        this.permalink = permalink;
    }
}
