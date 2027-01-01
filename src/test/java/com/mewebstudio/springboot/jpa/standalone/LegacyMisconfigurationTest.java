package com.mewebstudio.springboot.jpa.standalone;

import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugSource;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Formula;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.util.List;
import java.util.Map;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.CALLBACKS_DISABLED;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.assertStartFails;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.setupWarningsFor;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.withSessionFactory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves how the former and the new form can be mixed: what stops the application and what only causes a warning.
 * Runs without Spring and without a database. The entities keep their state in fields that nothing has to read.
 */
// The former contract can be mixed with the new one until it is removed in 1.0.0, but not in every way.
@SuppressWarnings("removal")
@ExtendWith(OutputCaptureExtension.class)
class LegacyMisconfigurationTest {
    /**
     * The message for an entity that never gets a slug, because nothing calls the listener for it.
     */
    private static final String WITHOUT_LISTENER = "{} implements ISluggable, but SlugListener is not registered "
        + "for it: add @EntityListeners(SlugListener.class) to the class";

    @Test
    @DisplayName("rejects a marked property next to a persistent slug of the former interface")
    void rejectsAMarkedPropertyNextToAPersistentSlug() {
        assertStartFails("{} has two properties for its slug: 'permalink' is marked with @Slug, and 'slug' of "
            + "ISlugSupport is persistent as well", Map.of(), TwoPersistentSlugs.class);
    }

    @Test
    @DisplayName("rejects the former annotation next to the new one")
    void rejectsTheFormerAnnotationNextToTheNewOne() {
        assertStartFails("{} uses both @SlugSource and the deprecated @SlugField: keep only @SlugSource",
            Map.of(), TwoSourceAnnotations.class);
    }

    @ParameterizedTest
    @ValueSource(classes = {LegacyAndSluggable.class, LegacyWithSlug.class, LegacyWithSource.class})
    @DisplayName("rejects a missing listener as soon as the entity uses something new")
    void rejectsAMissingListenerWithSomethingNew(Class<?> entity) {
        assertStartFails(WITHOUT_LISTENER, Map.of(), entity);
    }

    @Test
    @DisplayName("rejects a slug that is not persistent as soon as the entity uses something new")
    void rejectsATransientSlugWithSomethingNew() {
        assertStartFails("{} implements ISluggable, but has no property for the slug: mark one with @Slug",
            Map.of(), LegacyWithSourceOnly.class);
    }

    @Test
    @DisplayName("starts with a former entity although Hibernate calls no listeners")
    void startsAlthoughHibernateCallsNoListeners(CapturedOutput output) {
        withSessionFactory(List.of(LegacyWithoutListener.class), null, CALLBACKS_DISABLED, factory -> null);

        assertThat(setupWarningsFor(output, LegacyWithoutListener.class)).containsExactly(
            "{} implements the deprecated ISlugSupport, but hibernate.jpa_callbacks.enabled is false, so Hibernate "
                + "does not call SlugListener. As in 0.1.8, no slug is generated for it, and a slug that the "
                + "application sets is kept. 1.0.0 will reject it: remove that setting, or remove the interface if "
                + "the application sets all slugs");
    }

    @Test
    @DisplayName("starts with a former entity that has only a listener of a framework")
    void startsWithOnlyAListenerOfAFramework(CapturedOutput output) {
        withSessionFactory(LegacyWithAuditing.class, factory -> null);

        assertThat(setupWarningsFor(output, LegacyWithAuditing.class)).containsExactly(
            "{} implements the deprecated ISlugSupport, but SlugListener is not registered for it. As in 0.1.8, no "
                + "slug is generated for it, and a slug that the application sets is kept. 1.0.0 will reject it: add "
                + "@EntityListeners(SlugListener.class) to the class, or remove the interface if the application "
                + "sets all slugs");
    }

    @Test
    @DisplayName("starts with a former entity that has a computed property")
    void startsWithAFormerEntityThatHasAComputedProperty(CapturedOutput output) {
        withSessionFactory(LegacyWithFormula.class, factory -> null);

        assertThat(setupWarningsFor(output, LegacyWithFormula.class)).isEmpty();
    }

    @Test
    @DisplayName("starts with a former entity whose slug is never written")
    void startsWithAFormerEntityWhoseSlugIsNeverWritten(CapturedOutput output) {
        withSessionFactory(LegacyWithReadOnlySlug.class, factory -> null);

        assertThat(setupWarningsFor(output, LegacyWithReadOnlySlug.class)).containsExactly(
            "The slug of {} would never be stored: its property 'slug' is mapped with insertable = false and "
                + "updatable = false. As in 0.1.8, slugs are generated for it, but exist only in memory. 1.0.0 will "
                + "reject it: remove one of the two");
    }

    @Test
    @DisplayName("does not warn about an abstract entity")
    void doesNotWarnAboutAnAbstractEntity(CapturedOutput output) {
        withSessionFactory(LegacyOutline.class, factory -> null);

        assertThat(setupWarningsFor(output, LegacyOutline.class)).isEmpty();
    }

    /**
     * A persistent slug of the former interface next to a marked property.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class TwoPersistentSlugs extends LegacyBase {
        /**
         * The marked property.
         */
        @Slug
        private String permalink;
    }

    /**
     * Has an identifier and the slug of the former interface.
     */
    @MappedSuperclass
    public abstract static class LegacyBase implements com.mewebstudio.springboot.jpa.slug.ISlugSupport<String> {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The slug.
         */
        private String slug;

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
        public String getId() {
            return id;
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
        }
    }

    /**
     * Has the former annotation.
     */
    @MappedSuperclass
    public abstract static class LegacyNamed {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The former source of the slug.
         */
        @com.mewebstudio.springboot.jpa.slug.SlugField
        private String name;
    }

    /**
     * Has a source of each form.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class TwoSourceAnnotations extends LegacyNamed implements ISluggable {
        /**
         * The new source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        private String permalink;
    }

    /**
     * Nothing new, and no listener.
     */
    @Entity
    public static class LegacyWithoutListener extends LegacyBase {
    }

    /**
     * Nothing new, and only a listener of a framework.
     */
    @Entity
    @EntityListeners(AuditingEntityListener.class)
    public static class LegacyWithAuditing extends LegacyBase {
    }

    /**
     * Names the marker interface as well.
     */
    @Entity
    public static class LegacyAndSluggable extends LegacyBase implements ISluggable {
    }

    /**
     * Marks the slug of the former interface.
     */
    @Entity
    public static class LegacyWithSlug implements com.mewebstudio.springboot.jpa.slug.ISlugSupport<String> {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The slug.
         */
        @Slug
        private String slug;

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
        public String getId() {
            return id;
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
        }
    }

    /**
     * Uses the new annotation for the source.
     */
    @Entity
    public static class LegacyWithSource extends LegacyBase {
        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;
    }

    /**
     * Uses the new annotation for the source, and has no persistent slug.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class LegacyWithSourceOnly implements com.mewebstudio.springboot.jpa.slug.ISlugSupport<String> {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * Not persistent.
         */
        @Transient
        private String slug;

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
        public String getId() {
            return id;
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
        }
    }

    /**
     * An abstract entity, for which nothing is ever saved.
     */
    @Entity
    public abstract static class LegacyOutline {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The former source of the slug.
         */
        @com.mewebstudio.springboot.jpa.slug.SlugField
        private String title;
    }

    /**
     * Implements the former interface, and computes a value in the database.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class LegacyWithFormula extends LegacyBase {
        /**
         * The source of the slug.
         */
        @com.mewebstudio.springboot.jpa.slug.SlugField
        private String title;

        /**
         * Computed in every query. There is no column for it.
         */
        @Formula("upper(title)")
        private String heading;
    }

    /**
     * Implements the former interface with a slug that Hibernate reads, but never writes.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class LegacyWithReadOnlySlug implements com.mewebstudio.springboot.jpa.slug.ISlugSupport<String> {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug.
         */
        @com.mewebstudio.springboot.jpa.slug.SlugField
        private String title;

        /**
         * The slug.
         */
        @Column(insertable = false, updatable = false)
        private String slug;

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
        public String getId() {
            return id;
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return slug;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.slug = slug;
        }
    }
}
