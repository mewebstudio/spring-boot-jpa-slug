package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Memo;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Tariff;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import com.mewebstudio.springboot.jpa.slug.SlugAnnotationIT.Bulletin;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;

import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that entities and providers of the former form work as before, also together with the new form. Runs in a
 * Spring Boot context against PostgreSQL, with the cascade enabled.
 */
// The former contract for entities and providers has to keep working until it is removed in 1.0.0.
@SuppressWarnings("removal")
@SpringBootTest(classes = CascadeTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class LegacySlugSupportIT extends SlugIntegrationTest {
    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    LegacySlugSupportIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    /**
     * Runs code while a provider of the former form is set.
     *
     * @param <P>    The type of the provider.
     * @param create Creates the provider. Receives the current one.
     * @param block  The code.
     * @return The provider.
     */
    private <P extends ISlugProvider> P withFormerProvider(Function<ISlugProvider, P> create, Runnable block) {
        ISlugProvider previous = SlugRegistry.getSlugProvider();
        P provider = create.apply(previous);
        SlugRegistry.setSlugProvider(provider);
        try {
            block.run();
        } finally {
            SlugRegistry.setSlugProvider(previous);
        }
        return provider;
    }

    /**
     * Reads the stored slug of a journal.
     *
     * @param id The identifier.
     * @return The slug.
     */
    private String slugOfJournal(String id) {
        return stored(LegacyJournal.class, id).getSlug();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("generates unique slugs and keeps manual ones")
    void generatesUniqueSlugsAndKeepsManualOnes(boolean oneTransaction) {
        LegacyJournal manual = new LegacyJournal("j-4", "en", "Hello World");
        manual.setSlug("my-slug");
        List<LegacyJournal> journals = List.of(
            new LegacyJournal("j-1", "en", "Hello World"),
            new LegacyJournal("j-2", "tr", "Hello World"),
            new LegacyJournal("j-3", "en", "Hello World"),
            manual);

        if (oneTransaction) {
            inTransaction(() -> journals.forEach(entityManager::persist));
        } else {
            journals.forEach(this::persist);
        }
        assertThat(journals.stream().map(it -> slugOfJournal(it.getId())))
            .containsExactly("hello-world", "hello-world", "hello-world-2", "my-slug");

        journals.forEach(journal ->
            update(LegacyJournal.class, journal.getId(), it -> it.setTitle("Goodbye World")));
        assertThat(journals.stream().map(it -> slugOfJournal(it.getId())))
            .containsExactly("goodbye-world", "goodbye-world", "goodbye-world-2", "my-slug");
    }

    /**
     * Saves journals with the same title while a {@link ScopeProvider} is in place.
     *
     * @param oneTransaction Whether all of them are saved in the same transaction, or each in its own.
     * @param fields         What the provider passes on.
     * @param locales        The locale of each journal.
     * @return The stored slugs in the same order.
     */
    private List<String> slugsWithin(boolean oneTransaction, Map<String, Object> fields, String... locales) {
        List<LegacyJournal> journals = IntStream.range(0, locales.length)
            .mapToObj(index -> new LegacyJournal("j-" + index, locales[index], "Hello World"))
            .toList();
        withFormerProvider(next -> new ScopeProvider(next, fields), () -> {
            if (oneTransaction) {
                inTransaction(() -> journals.forEach(entityManager::persist));
            } else {
                journals.forEach(this::persist);
            }
        });
        return journals.stream().map(it -> slugOfJournal(it.getId())).toList();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a former provider can ask for slugs that are unique everywhere")
    void aFormerProviderCanAskForSlugsThatAreUniqueEverywhere(boolean oneTransaction) {
        assertThat(slugsWithin(oneTransaction, Map.of(), "en", "tr"))
            .containsExactly("hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a former provider can ask for slugs that are unique among other rows")
    void aFormerProviderCanAskForSlugsThatAreUniqueAmongOtherRows(boolean oneTransaction) {
        assertThat(slugsWithin(oneTransaction, Map.of("locale", "en", "unknown", 1), "tr", "en", "de"))
            .containsExactly("hello-world", "hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a field without a value from a former provider does not count")
    void aFieldWithoutAValueFromAFormerProviderDoesNotCount(boolean oneTransaction) {
        assertThat(slugsWithin(oneTransaction, Collections.singletonMap("locale", null), "en", "tr"))
            .containsExactly("hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a former provider cannot ask for slugs that a constraint forbids")
    void aFormerProviderCannotAskForSlugsThatAConstraintForbids(boolean oneTransaction) {
        assertThat(slugsWithin(oneTransaction, Map.of("locale", "en"), "tr", "tr"))
            .containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("a former provider can pass on a value of another numeric type")
    void aFormerProviderCanPassOnAValueOfAnotherNumericType() {
        List<Tariff> tariffs = List.of(
            new Tariff("t-0", new BigDecimal("1.0"), "Hello World"),
            new Tariff("t-1", new BigDecimal("2.0"), "Hello World"));

        withFormerProvider(next -> new ScopeProvider(next, Map.of("amount", 1)),
            () -> inTransaction(() -> tariffs.forEach(entityManager::persist)));

        assertThat(tariffs.stream().map(this::storedSlug)).containsExactly("hello-world", "hello-world");
    }

    @Test
    @DisplayName("cascades to dependents")
    void cascadesToDependents() {
        LegacyJournal journal = persist(new LegacyJournal("j-1", "en", "Tech"));
        LegacyIssue generated = persist(new LegacyIssue(journal, "News"));
        LegacyIssue manual = new LegacyIssue(journal, "News");
        manual.setSlug("my-slug");
        persist(manual);

        update(LegacyJournal.class, journal.getId(), it -> it.setTitle("Science"));

        assertThat(List.of(slugOfJournal("j-1"), stored(LegacyIssue.class, generated.getId()).getSlug(),
            stored(LegacyIssue.class, manual.getId()).getSlug()))
            .containsExactly("science", "science-news", "my-slug");
    }

    @Test
    @DisplayName("an entity with the former interface can keep its slug in the annotated property")
    void aFormerEntityCanKeepItsSlugInTheAnnotatedProperty() {
        persist(new Brochure("b-1", "Hello World"));
        assertThat(stored(Brochure.class, "b-1").getPermalink()).isEqualTo("hello-world");

        update(Brochure.class, "b-1", it -> it.setTitle("Goodbye World"));

        assertThat(stored(Brochure.class, "b-1").getPermalink()).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("a former provider receives an entity with the former interface itself")
    void aFormerProviderReceivesAFormerEntityItself() {
        LegacyJournal journal = new LegacyJournal("j-1", "en", "Hello World");

        PrefixProvider provider = withFormerProvider(PrefixProvider::new, () -> persist(journal));

        assertThat(provider.entities).containsExactly(journal);
        assertThat(slugOfJournal("j-1")).isEqualTo("custom-hello-world");
    }

    @Test
    @DisplayName("a former provider receives a view of any other entity")
    void aFormerProviderReceivesAViewOfOtherEntities() {
        Bulletin bulletin = new Bulletin("b-1", "en", "Hello World");

        PrefixProvider provider = withFormerProvider(PrefixProvider::new, () -> persist(bulletin));

        assertThat(provider.entities).hasSize(1);
        SlugEntityView view = (SlugEntityView) provider.entities.get(0);
        assertThat(view.getEntity()).isSameAs(bulletin);
        assertThat(List.of(view.getId(), view.getSlug())).containsExactly("b-1", "custom-hello-world");
        view.setSlug("my-slug");
        assertThat(bulletin.getPermalink()).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("the view has no identifier as long as a primitive one is still zero")
    void theViewHasNoIdentifierWhileAPrimitiveOneIsZero() {
        PrefixProvider provider = withFormerProvider(PrefixProvider::new, () -> persist(new Memo("Hello World")));

        assertThat(provider.ids).containsExactly((Object) null);
    }

    @Test
    @DisplayName("a new provider receives the entity itself even through a former one")
    void aNewProviderReceivesTheEntityThroughAFormerOne() {
        List<ISluggable> seen = new ArrayList<>();
        ISluggableProvider previous = SlugRegistry.getSluggableProvider();
        Bulletin bulletin = new Bulletin("b-1", "en", "Hello World");
        SlugRegistry.setSluggableProvider((entity, slug, compositeConstraintFields) -> {
            seen.add(entity);
            return previous.generateSlug(entity, slug, compositeConstraintFields);
        });
        try {
            withFormerProvider(PrefixProvider::new, () -> persist(bulletin));
        } finally {
            SlugRegistry.setSluggableProvider(previous);
        }

        assertThat(seen).containsExactly(bulletin);
        assertThat(stored(Bulletin.class, "b-1").getPermalink()).isEqualTo("custom-hello-world");
    }

    /**
     * Decides itself within which rows a slug has to be unique.
     *
     * @param next   The provider that it replaces.
     * @param fields The values by column name that it passes on instead of the ones it receives.
     */
    private record ScopeProvider(ISlugProvider next, Map<String, Object> fields) implements ISlugProvider {
        /**
         * Generates a slug.
         *
         * @param entity                    The entity.
         * @param slug                      The base slug.
         * @param compositeConstraintFields Not used.
         * @return The slug of the replaced provider.
         */
        @Override
        public String generateSlug(Object entity, String slug, Map<String, Object> compositeConstraintFields) {
            return next.generateSlug(entity, slug, fields);
        }
    }

    /**
     * A provider of the former form that records what it receives and changes the slug.
     */
    private static final class PrefixProvider implements ISlugProvider {
        /**
         * Does the actual work.
         */
        private final ISlugProvider next;

        /**
         * The received objects.
         */
        private final List<Object> entities = new ArrayList<>();

        /**
         * The identifiers of the received objects, at the time of the call.
         */
        private final List<Object> ids = new ArrayList<>();

        /**
         * Creates a provider.
         *
         * @param next Does the actual work.
         */
        private PrefixProvider(ISlugProvider next) {
            this.next = next;
        }

        /**
         * Records the call and puts a prefix in front of the slug.
         *
         * @param entity                    The entity or its view.
         * @param slug                      The base slug.
         * @param compositeConstraintFields The values of constraint columns.
         * @return The slug.
         */
        @Override
        public String generateSlug(Object entity, String slug, Map<String, Object> compositeConstraintFields) {
            entities.add(entity);
            ids.add(((ISlugSupport<?>) entity).getId());
            return "custom-" + next.generateSlug(entity, slug, compositeConstraintFields);
        }
    }

    /**
     * The former interface with a column of another name, unique per locale.
     */
    @Entity
    @Table(name = "legacy_journals",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "url_slug"}))
    @EntityListeners(SlugListener.class)
    public static class LegacyJournal implements ISlugSupport<String>, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Column(name = "url_slug", nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyJournal() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param locale Part of a unique constraint.
         * @param title  The source of the slug.
         */
        public LegacyJournal(String id, String locale, String title) {
            this.id = id;
            this.locale = locale;
            this.title = title;
        }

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
         * Changes the title.
         *
         * @param title The new value.
         */
        public void setTitle(String title) {
            this.title = title;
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

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(locale, title);
        }
    }

    /**
     * Depends on a journal, with a generated identifier.
     */
    @Entity
    @Table(name = "legacy_issues")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"journal.title", "title"})
    public static class LegacyIssue implements ISlugSupport<Long>, Valued {
        /**
         * Assigned by the database.
         */
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private LegacyJournal journal;

        /**
         * The second source of the slug.
         */
        private String title;

        /**
         * The slug.
         */
        @Column(unique = true, nullable = false)
        private String slug;

        /**
         * For Hibernate.
         */
        protected LegacyIssue() {
        }

        /**
         * Creates a new entity.
         *
         * @param journal The first source of the slug.
         * @param title   The second source of the slug.
         */
        public LegacyIssue(LegacyJournal journal, String title) {
            this.journal = journal;
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Override
        public Long getId() {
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

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(journal, title);
        }
    }

    /**
     * The slug of the former interface is another form of the annotated property.
     */
    @Entity
    @Table(name = "brochures")
    @EntityListeners(SlugListener.class)
    public static class Brochure implements ISlugSupport<String>, Valued {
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
         * Where the slug is stored.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Brochure() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Brochure(String id, String title) {
            this.id = id;
            this.title = title;
        }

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
         * Changes the title.
         *
         * @param title The new value.
         */
        public void setTitle(String title) {
            this.title = title;
        }

        /**
         * Reads the stored slug.
         *
         * @return The slug.
         */
        public String getPermalink() {
            return permalink;
        }

        /**
         * Reads the slug as a path.
         *
         * @return The slug with a slash in front of it.
         */
        @Override
        @Transient
        public String getSlug() {
            return permalink == null ? null : "/" + permalink;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value, with or without the slash.
         */
        @Override
        public void setSlug(String slug) {
            this.permalink = slug == null || !slug.startsWith("/") ? slug : slug.substring(1);
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(title);
        }
    }
}
