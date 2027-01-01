package com.mewebstudio.springboot.jpa.standalone;

import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugSource;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.ExcludeDefaultListeners;
import jakarta.persistence.ExcludeSuperclassListeners;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Transient;
import jakarta.persistence.metamodel.EntityType;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.Formula;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.jpa.event.spi.CallbackRegistry;
import org.hibernate.jpa.event.spi.CallbackType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.CALLBACKS_DISABLED;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.assertStartFails;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.setupWarningsFor;
import static com.mewebstudio.springboot.jpa.standalone.SessionFactories.withSessionFactory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Proves that a slug that cannot work stops the application from starting, with a message that names the entity and the
 * reason. Runs without Spring and without a database.
 */
@ExtendWith(OutputCaptureExtension.class)
public class SlugMisconfigurationTest {
    /**
     * Opens the element that declares the listener in a mapping file.
     */
    private static final String LISTENER = "<entity-listener class='" + SlugListener.class.getName() + "'>";

    @Test
    @DisplayName("accepts one annotated property")
    void acceptsOneAnnotatedProperty() {
        assertThat(entitiesOf(null, Correct.class)).containsExactly(Correct.class);
    }

    @ParameterizedTest
    @MethodSource("misconfigurations")
    @DisplayName("fails at start-up")
    void failsAtStartUp(Class<?> entity, String message) {
        assertStartFails(message, Map.of(), entity);
    }

    @Test
    @DisplayName("accepts computed properties next to the slug and elsewhere")
    void acceptsComputedProperties() {
        assertThat(entitiesOf(null, WithFormula.class, UnrelatedWithFormula.class))
            .containsExactlyInAnyOrder(WithFormula.class, UnrelatedWithFormula.class);
    }

    @Test
    @DisplayName("accepts a slug that is only written on insert")
    void acceptsASlugThatIsOnlyWrittenOnInsert() {
        assertThat(entitiesOf(null, PermanentSlug.class)).containsExactly(PermanentSlug.class);
    }

    @Test
    @DisplayName("accepts a listener that is declared for a parent entity")
    void acceptsAListenerOfAParentEntity() {
        assertThat(entitiesOf(null, Parent.class, Child.class)).containsExactlyInAnyOrder(Parent.class, Child.class);
    }

    @Test
    @DisplayName("lets subclasses complete an abstract entity")
    void letsSubclassesCompleteAnAbstractEntity() {
        assertThat(entitiesOf(null, Outline.class, Completed.class))
            .containsExactlyInAnyOrder(Outline.class, Completed.class);
    }

    @Test
    @DisplayName("accepts a listener that a mapping file declares for the entity")
    void acceptsAListenerOfAMappingFile() {
        assertThat(entitiesOf(mappingOf(WithoutListener.class, ""), WithoutListener.class))
            .containsExactly(WithoutListener.class);
    }

    @Test
    @DisplayName("warns if a mapping file leaves the listener without one of its callbacks")
    void warnsIfAMappingFileLeavesOutACallback(CapturedOutput output) {
        String callbacks = "<pre-persist method-name='handle'/>";
        // Hibernate 6 then ignores the annotations of the listener, Hibernate 7 does not
        List<CallbackType> missing = withSessionFactory(
            List.of(Unrelated.class), mappingOf(Unrelated.class, callbacks), Map.of(), factory -> {
                CallbackRegistry registry =
                    factory.unwrap(SessionFactoryImplementor.class).getEventEngine().getCallbackRegistry();
                return Stream.of(CallbackType.PRE_PERSIST, CallbackType.PRE_UPDATE)
                    .filter(type -> !registry.hasRegisteredCallbacks(Unrelated.class, type))
                    .toList();
            });

        entitiesOf(mappingOf(WithoutListener.class, callbacks), WithoutListener.class);

        String warning = "SlugListener is registered for {}, but not for " + missing + ", so nothing generates its "
            + "slug at that point. If an orm.xml declares the listener, remove <pre-persist> and <pre-update> from "
            + "its <entity-listener>: Hibernate 6 ignores the annotations of the listener otherwise";
        assertThat(setupWarningsFor(output, WithoutListener.class))
            .isEqualTo(missing.isEmpty() ? List.of() : List.of(warning));
    }

    @Test
    @DisplayName("warns if only another listener can generate the slug")
    void warnsIfOnlyAnotherListenerCanGenerateTheSlug(CapturedOutput output) {
        entitiesOf(null, WithOtherListener.class);

        assertThat(setupWarningsFor(output, WithOtherListener.class)).containsExactly(
            "{} has a slug, but SlugListener is not registered for it, only [" + OtherListener.class.getName()
                + "]. It gets a slug only if one of them calls SlugListener. To make that explicit, add "
                + "@EntityListeners(SlugListener.class) to the class");
    }

    @Test
    @DisplayName("does not warn about a correct entity")
    void doesNotWarnAboutACorrectEntity(CapturedOutput output) {
        entitiesOf(null, Correct.class, Parent.class, Child.class, Unrelated.class);

        assertThat(output.toString().lines().filter(it -> it.contains("SlugRequirements"))).isEmpty();
    }

    @Test
    @DisplayName("fails if Hibernate calls no listeners at all")
    void failsIfHibernateCallsNoListeners() {
        String message = "{} implements ISluggable, but hibernate.jpa_callbacks.enabled is false, so Hibernate does "
            + "not call SlugListener: remove that setting";
        assertStartFails(message, CALLBACKS_DISABLED, Correct.class);
        assertStartFails(message, CALLBACKS_DISABLED, WithOtherListener.class);
        assertThat(withSessionFactory(List.of(Unrelated.class), null, CALLBACKS_DISABLED, SessionFactory::isOpen))
            .isTrue();
    }

    @Test
    @DisplayName("accepts a listener that a mapping file declares for all entities, unless one excludes it")
    void acceptsADefaultListenerOfAMappingFile() {
        String mapping = "<persistence-unit-metadata><persistence-unit-defaults><entity-listeners>" + LISTENER
            + "</entity-listener></entity-listeners></persistence-unit-defaults></persistence-unit-metadata>";

        assertThat(entitiesOf(mapping, WithoutListener.class)).containsExactly(WithoutListener.class);
        assertThatThrownBy(() -> entitiesOf(mapping, WithExcludedDefaultListener.class))
            .hasStackTraceContaining("SlugListener is not registered for it: add");
    }

    /**
     * Declares the listener for an entity in a mapping file.
     *
     * @param entity    The entity class.
     * @param callbacks The callback elements of the listener, or nothing to leave them to its annotations.
     * @return The content of the file.
     */
    private static String mappingOf(Class<?> entity, String callbacks) {
        return "<entity class=\"" + entity.getName() + "\" access=\"FIELD\"><entity-listeners>" + LISTENER
            + callbacks + "</entity-listener></entity-listeners></entity>";
    }

    /**
     * Starts Hibernate and returns the entities that it knows.
     *
     * @param mapping  The content of a mapping file, or null for none.
     * @param entities The entity classes.
     * @return The classes of the entities.
     */
    private static List<Class<?>> entitiesOf(String mapping, Class<?>... entities) {
        return withSessionFactory(List.of(entities), mapping, Map.of(), factory -> factory.getMetamodel()
            .getEntities().stream().<Class<?>>map(EntityType::getJavaType).toList());
    }

    /**
     * The wrong entities.
     *
     * @return Each entity with the message that it has to cause. The name of the entity replaces {@code {}}.
     */
    private static Stream<Arguments> misconfigurations() {
        String noColumn = " of {} is not possible: "
            + "it is not a persistent property with a column of its own, or it is the identifier";
        String withoutInterface =
            "{} uses @Slug or @SlugSource, but does not implement ISluggable: add the interface to the class";
        String withoutListener = "{} implements ISluggable, but SlugListener is not registered for it: "
            + "add @EntityListeners(SlugListener.class) to the class";
        return Stream.of(
            arguments(TwoSlugs.class, "{} has more than one property marked with @Slug: [alias, permalink]"),
            arguments(TwoSlugsInHierarchy.class,
                "{} has more than one property marked with @Slug: [alias, permalink]"),
            arguments(NumericSlug.class,
                "@Slug on 'number' of {} is not possible: it has to be a String, but is a java.lang.Long"),
            arguments(TransientSlug.class, "@Slug on 'permalink'" + noColumn),
            arguments(SlugAsFormula.class, "@Slug on 'permalink'" + noColumn),
            arguments(ReadOnlySlug.class, "The slug of {} would never be stored: its property 'permalink' is mapped "
                + "with insertable = false and updatable = false. Remove one of the two"),
            arguments(SlugAsIdentifier.class, "@Slug on 'code'" + noColumn),
            arguments(SlugInEmbeddedObject.class, "@Slug on [permalink] of " + Address.class.getName()
                + " is not possible: {} has to declare its slug itself, not in an embedded object"),
            arguments(SlugWithoutInterface.class, withoutInterface),
            arguments(SourceWithoutInterface.class, withoutInterface),
            arguments(WithoutSlug.class,
                "{} implements ISluggable, but has no property for the slug: mark one with @Slug"),
            arguments(WithoutListener.class, withoutListener),
            arguments(WithOwnCallbacks.class, withoutListener),
            arguments(WithLateListener.class, withoutListener),
            arguments(WithExcludedListener.class, withoutListener)
        );
    }

    /**
     * Marks a property, but does not implement the interface.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class SlugWithoutInterface {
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
    }

    /**
     * Has a source for a slug, but does not implement the interface.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class SourceWithoutInterface {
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
    }

    /**
     * Has a source for a slug, but no property for it.
     */
    @Entity
    public static class WithoutSlug extends Identified {
        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;
    }

    /**
     * Does not mention the listener.
     */
    @Entity
    public static class WithoutListener implements ISluggable {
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
    }

    /**
     * Listens to changes of an entity for reasons that have nothing to do with slugs.
     */
    public static class OtherListener {
        /**
         * Does nothing.
         *
         * @param entity Not used.
         */
        @PreUpdate
        void handle(Object entity) {
        }
    }

    /**
     * Has another listener, which could call the one for slugs.
     */
    @Entity
    @EntityListeners(OtherListener.class)
    public static class WithOtherListener implements ISluggable {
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
    }

    /**
     * Listens to an entity when it is too late for a slug.
     */
    public static class LateListener {
        /**
         * Does nothing.
         *
         * @param entity Not used.
         */
        @PostPersist
        void handle(Object entity) {
        }
    }

    /**
     * Has another listener, which cannot provide the slug.
     */
    @Entity
    @EntityListeners(LateListener.class)
    public static class WithLateListener implements ISluggable {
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
    }

    /**
     * Has callbacks of its own, but no listener.
     */
    @Entity
    public static class WithOwnCallbacks implements ISluggable {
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
         * Does nothing.
         */
        @PrePersist
        @PreUpdate
        void touch() {
        }
    }

    /**
     * Uses nothing of the library.
     */
    @Entity
    public static class Unrelated {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;
    }

    /**
     * Excludes the listener that it inherits.
     */
    @Entity
    @ExcludeSuperclassListeners
    public static class WithExcludedListener extends WithPermalink {
    }

    /**
     * Excludes the listener that a mapping file declares for all entities.
     */
    @Entity
    @ExcludeDefaultListeners
    public static class WithExcludedDefaultListener implements ISluggable {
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
    }

    /**
     * An entity whose subclass inherits the listener.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class Parent implements ISluggable {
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
    }

    /**
     * Inherits everything from another entity.
     */
    @Entity
    public static class Child extends Parent {
    }

    /**
     * Leaves the rest to its subclasses: nothing is ever saved as an instance of an abstract entity.
     */
    @Entity
    public abstract static class Outline implements ISluggable {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;
    }

    /**
     * Has what {@link Outline} lacks.
     */
    @Entity
    @EntityListeners(SlugListener.class)
    public static class Completed extends Outline {
        /**
         * The slug.
         */
        @Slug
        private String permalink;
    }

    /**
     * Provides an identifier, so that the entities below are wrong in one respect only.
     */
    @MappedSuperclass
    @EntityListeners(SlugListener.class)
    public abstract static class Identified implements ISluggable {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * For Hibernate.
         */
        protected Identified() {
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
         * Changes the identifier.
         *
         * @param id The new value.
         */
        public void setId(String id) {
            this.id = id;
        }
    }

    /**
     * Marks two properties.
     */
    @Entity(name = "TwoSlugs")
    public static class TwoSlugs extends Identified {
        /**
         * The one marked property.
         */
        @Slug
        private String permalink;

        /**
         * The other marked property.
         */
        @Slug
        private String alias;

        /**
         * For Hibernate.
         */
        protected TwoSlugs() {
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

        /**
         * Reads the alias.
         *
         * @return The alias.
         */
        public String getAlias() {
            return alias;
        }

        /**
         * Changes the alias.
         *
         * @param alias The new value.
         */
        public void setAlias(String alias) {
            this.alias = alias;
        }
    }

    /**
     * Marks a property that its entities inherit.
     */
    @MappedSuperclass
    public abstract static class WithPermalink extends Identified {
        /**
         * The slug.
         */
        @Slug
        private String permalink;

        /**
         * For Hibernate.
         */
        protected WithPermalink() {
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

    /**
     * Marks a second property next to the inherited one.
     */
    @Entity(name = "TwoSlugsInHierarchy")
    public static class TwoSlugsInHierarchy extends WithPermalink {
        /**
         * The second marked property.
         */
        @Slug
        private String alias;

        /**
         * For Hibernate.
         */
        protected TwoSlugsInHierarchy() {
        }

        /**
         * Reads the alias.
         *
         * @return The alias.
         */
        public String getAlias() {
            return alias;
        }

        /**
         * Changes the alias.
         *
         * @param alias The new value.
         */
        public void setAlias(String alias) {
            this.alias = alias;
        }
    }

    /**
     * Marks a property that is not a text.
     */
    @Entity(name = "NumericSlug")
    public static class NumericSlug extends Identified {
        /**
         * A number cannot be a slug.
         */
        @Slug
        private Long number;

        /**
         * For Hibernate.
         */
        protected NumericSlug() {
        }

        /**
         * Reads the number.
         *
         * @return The number.
         */
        public Long getNumber() {
            return number;
        }

        /**
         * Changes the number.
         *
         * @param number The new value.
         */
        public void setNumber(Long number) {
            this.number = number;
        }
    }

    /**
     * Marks a property that is not persistent.
     */
    @Entity(name = "TransientSlug")
    public static class TransientSlug extends Identified {
        /**
         * There is no column for it.
         */
        @Slug
        @Transient
        private String permalink;

        /**
         * For Hibernate.
         */
        protected TransientSlug() {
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

    /**
     * Marks its identifier.
     */
    @Entity(name = "SlugAsIdentifier")
    public static class SlugAsIdentifier implements ISluggable {
        /**
         * The identifier must not change, a slug can.
         */
        @Id
        @Slug
        private String code;

        /**
         * For Hibernate.
         */
        protected SlugAsIdentifier() {
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public String getCode() {
            return code;
        }

        /**
         * Changes the identifier.
         *
         * @param code The new value.
         */
        public void setCode(String code) {
            this.code = code;
        }
    }

    /**
     * Marks a property, but is not an entity.
     */
    @Embeddable
    public static class Address {
        /**
         * The slug.
         */
        @Slug
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Address() {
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

    /**
     * Hides the marked property in an embedded object.
     */
    @Entity(name = "SlugInEmbeddedObject")
    public static class SlugInEmbeddedObject extends Identified {
        /**
         * The embedded object.
         */
        @Embedded
        private Address address;

        /**
         * For Hibernate.
         */
        protected SlugInEmbeddedObject() {
        }

        /**
         * Reads the address.
         *
         * @return The address.
         */
        public Address getAddress() {
            return address;
        }

        /**
         * Changes the address.
         *
         * @param address The new value.
         */
        public void setAddress(Address address) {
            this.address = address;
        }
    }

    /**
     * Has nothing wrong.
     */
    @Entity(name = "Correct")
    public static class Correct extends WithPermalink {
        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * For Hibernate.
         */
        protected Correct() {
        }

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Changes the title.
         *
         * @param title The new value.
         */
        public void setTitle(String title) {
            this.title = title;
        }
    }

    /**
     * Computes a value in the database, next to a slug.
     */
    @Entity
    public static class WithFormula extends WithPermalink {
        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * Computed in every query. There is no column for it.
         */
        @Formula("upper(title)")
        private String heading;
    }

    /**
     * Computes a value in the database, and has nothing to do with slugs.
     */
    @Entity
    public static class UnrelatedWithFormula {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * Computed in every query. It has the name that the property for the slug used to have.
         */
        @Formula("upper(id)")
        private String slug;
    }

    /**
     * Marks a value that is computed in the database.
     */
    @Entity
    public static class SlugAsFormula extends Identified {
        /**
         * There is no column for it.
         */
        @Slug
        @Formula("lower(id)")
        private String permalink;
    }

    /**
     * Marks a property that Hibernate reads, but never writes.
     */
    @Entity
    public static class ReadOnlySlug extends Identified {
        /**
         * The slug would be lost.
         */
        @Slug
        @Column(insertable = false, updatable = false)
        private String permalink;
    }

    /**
     * Has a slug that is stored on insert, and stays as it is.
     */
    @Entity
    public static class PermanentSlug extends Identified {
        /**
         * The slug.
         */
        @Slug
        @Column(updatable = false)
        private String permalink;
    }
}
