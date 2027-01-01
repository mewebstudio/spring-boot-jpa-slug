package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Memo;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Permalinked;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.util.Arrays;
import java.util.Collections;

import org.hibernate.annotations.Formula;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves what works for the property marked with {@link Slug}, whatever its name is. Runs in a Spring Boot context against PostgreSQL, with the cascade enabled.
 */
@SpringBootTest(classes = CascadeTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SlugAnnotationIT extends SlugIntegrationTest {
    /**
     * Offers the check for existing slugs.
     */
    private final SlugAutoConfiguration slugConfiguration;

    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     * @param slugConfiguration    Offers the check for existing slugs.
     */
    SlugAnnotationIT(
        EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc, SlugAutoConfiguration slugConfiguration
    ) {
        super(entityManagerFactory, jdbc);
        this.slugConfiguration = slugConfiguration;
    }

    /**
     * Reads the slug of a bookmark from the database.
     *
     * @param bookmark Any instance of it.
     * @return The stored slug.
     */
    private String permalinkOf(Bookmark bookmark) {
        return stored(Bookmark.class, bookmark.getId()).getPermalink();
    }

    /**
     * Reads the slug of a bulletin from the database.
     *
     * @param bulletin Any instance of it.
     * @return The stored slug.
     */
    private String permalinkOf(Bulletin bulletin) {
        return stored(Bulletin.class, bulletin.getCode()).getPermalink();
    }

    /**
     * Reads the slug of a chapter from the database.
     *
     * @param chapter Any instance of it.
     * @return The stored slug.
     */
    private String anchorOf(Chapter chapter) {
        return stored(Chapter.class, chapter.getCode()).getAnchor();
    }

    /**
     * Reads the slugs of both coupons from the database.
     *
     * @return The stored slugs.
     */
    private List<String> permalinksOfCoupons() {
        return Stream.of("SPRING", "SUMMER").map(code -> stored(Coupon.class, code).getPermalink()).toList();
    }

    /**
     * Saves entities.
     *
     * @param oneTransaction Whether all of them are saved in the same transaction, or each in its own.
     * @param entities       The entities.
     */
    private void saveAll(boolean oneTransaction, List<?> entities) {
        if (oneTransaction) {
            inTransaction(() -> entities.forEach(entityManager::persist));
        } else {
            entities.forEach(this::persist);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("generates unique slugs")
    void generatesUniqueSlugs(boolean oneTransaction) {
        List<Bookmark> bookmarks = Stream.generate(() -> new Bookmark("Hello World")).limit(3).toList();

        saveAll(oneTransaction, bookmarks);

        assertThat(bookmarks.stream().map(this::permalinkOf))
            .containsExactly("hello-world", "hello-world-2", "hello-world-3");
    }

    /**
     * One entity of every kind whose slug property is called "permalink".
     *
     * @return The entities.
     */
    private static Stream<Permalinked> permalinked() {
        return Stream.of(new Bulletin("b-1", "en", "Hello World"), new Notice("n-1", "Hello World"),
            new Concert("e-1", "Hello World"), new Loan(new ShelfMark("A", 1), "Hello World"),
            new Seat("A", 1, "Hello World"), new Invitation("a", 1, "Hello World"),
            new Coupon("SPRING", "Hello World"), new Memo("Hello World"));
    }

    @ParameterizedTest
    @MethodSource("permalinked")
    @DisplayName("keeps a slug that the application assigns to a property with another name")
    void keepsAnAssignedSlugInAPropertyWithAnotherName(Permalinked entity) {
        entity.setPermalink("assigned-by-hand");

        persist(entity);

        Object id = entityManagerFactory.getPersistenceUnitUtil().getIdentifier(entity);
        assertThat(stored(entity.getClass(), id).getPermalink()).isEqualTo("assigned-by-hand");
    }

    @Test
    @DisplayName("follows the source and keeps manual slugs")
    void followsTheSourceAndKeepsManualSlugs() {
        Bookmark generated = persist(new Bookmark("Hello World"));
        Bookmark manual = persist(new Bookmark("Hello World", "my-slug"));
        List<Bookmark> both = List.of(generated, manual);

        both.forEach(it -> update(Bookmark.class, it.getId(), managed -> managed.setNote("changed")));
        assertThat(both.stream().map(this::permalinkOf)).containsExactly("hello-world", "my-slug");

        both.forEach(it -> update(Bookmark.class, it.getId(), managed -> managed.setTitle("Goodbye World")));
        assertThat(both.stream().map(this::permalinkOf)).containsExactly("goodbye-world", "my-slug");

        update(Bookmark.class, manual.getId(), it -> it.setPermalink(null));
        assertThat(permalinkOf(manual)).isEqualTo("goodbye-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("supports property access and a composite constraint on another column name")
    void supportsPropertyAccess(boolean oneTransaction) {
        List<Bulletin> bulletins = List.of(
            new Bulletin("b-1", "en", "Hello World"),
            new Bulletin("b-2", "tr", "Hello World"),
            new Bulletin("b-3", "en", "Hello World"));

        saveAll(oneTransaction, bulletins);

        assertThat(bulletins.stream().map(this::permalinkOf))
            .containsExactly("hello-world", "hello-world", "hello-world-2");

        update(Bulletin.class, "b-3", it -> it.setTitle("Hello, World!"));
        assertThat(permalinkOf(bulletins.get(2))).isEqualTo("hello-world-2");
        update(Bulletin.class, "b-3", it -> {
            it.setLocale("de");
            it.setTitle("Goodbye World");
        });
        assertThat(permalinkOf(bulletins.get(2))).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("slugExists looks into the annotated property")
    void slugExistsLooksIntoTheAnnotatedProperty() {
        Bulletin bulletin = persist(new Bulletin("b-1", "en", "Hello World"));

        assertThat(slugConfiguration.slugExists(Bulletin.class, "hello-world", null)).isTrue();
        assertThat(slugConfiguration.slugExists(Bulletin.class, "hello-world", bulletin.getCode())).isFalse();
        assertThat(slugConfiguration.slugExists(Bulletin.class, "hello-world", null, Map.of("locale", "tr")))
            .isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("finds the annotation in a mapped superclass")
    void findsTheAnnotationInAMappedSuperclass(boolean oneTransaction) {
        List<Linkable> links = List.of(new Notice("n-1", "Hello World"), new Reminder("r-1", "Hello World"),
            new Reminder("r-2", "Hello World"));

        saveAll(oneTransaction, links);

        assertThat(links.stream().map(it -> stored(it.getClass(), it.getId()).getPermalink()))
            .containsExactly("hello-world", "hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("finds the annotation in a parent entity")
    void findsTheAnnotationInAParentEntity(boolean oneTransaction) {
        List<Event> events = List.of(new Concert("e-1", "Hello World"), new Fair("e-2", "Hello World"));

        saveAll(oneTransaction, events);

        assertThat(events.stream().map(it -> stored(it.getClass(), it.getId()).getPermalink()))
            .containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("cascades between entities whose slug properties have different names")
    void cascadesBetweenSlugPropertiesWithDifferentNames() {
        Volume volume = persist(new Volume("v-1", "Tech"));
        List<String> locales = List.of("en", "tr", "en");
        List<Chapter> generated = Stream.of(0, 1, 2)
            .map(i -> persist(new Chapter("c-" + i, locales.get(i), volume, "News")))
            .toList();
        Chapter manual = new Chapter("c-9", "en", volume, "News");
        manual.setAnchor("my-slug");
        persist(manual);
        assertThat(generated.stream().map(this::anchorOf))
            .containsExactly("tech-news", "tech-news", "tech-news-2");

        inTransaction(() -> {
            Chapter managed = entityManager.find(Chapter.class, "c-1");
            entityManager.find(Volume.class, volume.getId()).setName("Science");
            entityManager.flush();
            assertThat(managed.getAnchor()).isEqualTo("science-news");
        });

        assertThat(generated.stream().map(this::anchorOf))
            .containsExactlyInAnyOrder("science-news", "science-news", "science-news-2");
        assertThat(anchorOf(manual)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("supports composite identifiers")
    void supportsCompositeIdentifiers() {
        List<ShelfMark> marks = List.of(new ShelfMark("A", 1), new ShelfMark("A", 2));
        marks.forEach(it -> persist(new Loan(it, "Hello World")));
        marks.forEach(it -> persist(new Seat(it.getRoom(), it.getNumber(), "Hello World")));

        marks.forEach(mark -> update(Loan.class, mark, it -> it.setTitle("Hello, World!")));
        marks.forEach(mark -> update(Seat.class, mark, it -> it.setTitle("Hello, World!")));

        List<String> slugs = inTransaction(() -> Stream.concat(
            marks.stream().map(it -> entityManager.find(Loan.class, it).getPermalink()),
            marks.stream().map(it -> entityManager.find(Seat.class, it).getPermalink())).toList());
        assertThat(slugs).containsExactly("hello-world", "hello-world-2", "hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("a custom provider receives the entity itself")
    void aCustomProviderReceivesTheEntity() {
        Bulletin bulletin = persist(new Bulletin("b-1", "en", "Hello World"));
        ISluggableProvider provider = SlugRegistry.getSluggableProvider();
        List<Object> seen = new ArrayList<>();
        SlugRegistry.setSluggableProvider((entity, slug, compositeConstraintFields) -> {
            seen.addAll(List.of(entity, slug, compositeConstraintFields));
            return "custom-" + provider.generateSlug(entity, slug, compositeConstraintFields);
        });
        Bulletin managed;
        try {
            managed = inTransaction(() -> {
                Bulletin found = entityManager.find(Bulletin.class, bulletin.getCode());
                found.setTitle("Goodbye World");
                return found;
            });
        } finally {
            SlugRegistry.setSluggableProvider(provider);
        }

        assertThat(seen).containsExactly(managed, "goodbye-world", Map.of("locale", "en"));
        assertThat(permalinkOf(bulletin)).isEqualTo("custom-goodbye-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("supports a single identifier with any name")
    void supportsAnIdentifierWithAnyName(boolean oneTransaction) {
        List<Coupon> coupons =
            List.of(new Coupon("SPRING", "Hello World"), new Coupon("SUMMER", "Hello World"));
        ISluggableProvider provider = SlugRegistry.getSluggableProvider();
        List<String> seen = new ArrayList<>();
        SlugRegistry.setSluggableProvider((entity, slug, compositeConstraintFields) -> {
            seen.add(((Coupon) entity).getCode());
            return provider.generateSlug(entity, slug, compositeConstraintFields);
        });
        try {
            saveAll(oneTransaction, coupons);
            assertThat(permalinksOfCoupons()).containsExactly("hello-world", "hello-world-2");

            // Its own slug is free for an entity: that takes the identifier
            update(Coupon.class, "SUMMER", it -> it.setTitle("Hello, World!"));
            assertThat(permalinksOfCoupons()).containsExactly("hello-world", "hello-world-2");

            update(Coupon.class, "SPRING", it -> it.setTitle("Goodbye World"));
            assertThat(permalinksOfCoupons()).containsExactly("goodbye-world", "hello-world-2");
        } finally {
            SlugRegistry.setSluggableProvider(provider);
        }

        assertThat(seen).containsExactly("SPRING", "SUMMER", "SPRING");
        assertThat(slugConfiguration.slugExists(Coupon.class, "goodbye-world", "SPRING")).isFalse();
        assertThat(slugConfiguration.slugExists(Coupon.class, "goodbye-world", "SUMMER")).isTrue();
    }

    @Test
    @DisplayName("supports a composite identifier with a part called id")
    void supportsACompositeIdentifierWithAPartCalledId() {
        List<TenantKey> keys = List.of(new TenantKey("a", 1), new TenantKey("b", 1));
        persist(new Invitation("a", 1, "Hello World"));
        persist(new Invitation("b", 1, "Hello World"));

        keys.forEach(key -> update(Invitation.class, key, it -> it.setTitle("Goodbye World")));

        assertThat(keys.stream().map(key -> stored(Invitation.class, key).getPermalink()))
            .containsExactly("goodbye-world", "goodbye-world-2");
        assertThat(keys.stream().map(key -> slugConfiguration.slugExists(Invitation.class, "goodbye-world", key)))
            .containsExactly(false, true);
    }

    @Test
    @DisplayName("builds a slug from a value that the database computes")
    void buildsASlugFromAValueThatTheDatabaseComputes() {
        persist(new Parcel("p-1", "Books", 20));
        assertThat(stored(Parcel.class, "p-1").getPermalink())
            .describedAs("nothing is computed before the insert")
            .isEqualTo("books");

        update(Parcel.class, "p-1", it -> it.setPermalink(null));
        assertThat(stored(Parcel.class, "p-1").getPermalink()).isEqualTo("books-large");

        update(Parcel.class, "p-1", it -> it.setTitle("Tools"));
        assertThat(stored(Parcel.class, "p-1").getPermalink()).isEqualTo("tools-large");
    }

    @Test
    @DisplayName("ignores an entity that has nothing to do with slugs")
    void ignoresAnEntityThatHasNothingToDoWithSlugs() {
        persist(new Counter("c-1"));

        assertThat(stored(Counter.class, "c-1")).isNotNull();
    }

    /**
     * Field access. The database sequence issues the id after the slug has been generated, and it is never null.
     */
    @Entity(name = "Bookmark")
    @Table(name = "bookmarks")
    @EntityListeners(SlugListener.class)
    public static class Bookmark implements ISluggable, Valued {
        /**
         * Issued by a sequence. It is 0 until then, not null.
         */
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        private long id;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * Not part of the slug: a change of it must leave the slug alone.
         */
        private String note;

        /**
         * For Hibernate.
         */
        protected Bookmark() {
        }

        /**
         * Creates a new entity.
         *
         * @param title The source of the slug.
         */
        public Bookmark(String title) {
            this.title = title;
        }

        /**
         * Creates a new entity.
         *
         * @param title     The source of the slug.
         * @param permalink A slug that the application chooses.
         */
        public Bookmark(String title, String permalink) {
            this.title = title;
            this.permalink = permalink;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public long getId() {
            return id;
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
         * Reads the note.
         *
         * @return The note.
         */
        public String getNote() {
            return note;
        }

        /**
         * Changes the note.
         *
         * @param note The new value.
         */
        public void setNote(String note) {
            this.note = note;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getTitle(), getNote());
        }
    }

    /**
     * Property access, an identifier that is not called "id", and a column that is not named after the property.
     */
    @Entity(name = "Bulletin")
    @Table(name = "bulletins",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "url_slug"}))
    @EntityListeners(SlugListener.class)
    public static class Bulletin implements Permalinked, Valued {
        /**
         * Assigned by the application.
         */
        private String code;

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
         * The slug, in a column of another name. The annotation is on the getter.
         */
        @Slug
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Bulletin() {
        }

        /**
         * Creates a new entity.
         *
         * @param code   Assigned by the application.
         * @param locale Part of a unique constraint.
         * @param title  The source of the slug.
         */
        public Bulletin(String code, String locale, String title) {
            this.code = code;
            this.locale = locale;
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        @Id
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

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Changes the locale.
         *
         * @param locale The new value.
         */
        public void setLocale(String locale) {
            this.locale = locale;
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

        /**
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Slug
        @Column(name = "url_slug", nullable = false)
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Changes the permalink.
         *
         * @param permalink The new value.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getLocale(), getTitle());
        }
    }

    /**
     * A mapped superclass that marks the property for the slug of its entities.
     */
    @MappedSuperclass
    @EntityListeners(SlugListener.class)
    public abstract static class Linkable implements Permalinked, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Linkable() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Linkable(String id, String title) {
            this.id = id;
            this.title = title;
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

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * One entity type with the slug of {@link Linkable}.
     */
    @Entity(name = "Notice")
    @Table(name = "notices")
    public static class Notice extends Linkable {
        /**
         * For Hibernate.
         */
        protected Notice() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Notice(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another entity type with the slug of {@link Linkable}, in a table of its own.
     */
    @Entity(name = "Reminder")
    @Table(name = "reminders")
    public static class Reminder extends Linkable {
        /**
         * For Hibernate.
         */
        protected Reminder() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Reminder(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Single table: the subclasses inherit the annotated property and share its constraint.
     */
    @Entity(name = "Event")
    @Table(name = "events")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @EntityListeners(SlugListener.class)
    public abstract static class Event implements Permalinked, Valued {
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
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Event() {
        }

        /**
         * Sets what all subclasses have.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        protected Event(String id, String title) {
            this.id = id;
            this.title = title;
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

        /**
         * Reads the title.
         *
         * @return The title.
         */
        public String getTitle() {
            return title;
        }

        /**
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * One type of {@link Event}.
     */
    @Entity(name = "Concert")
    public static class Concert extends Event {
        /**
         * For Hibernate.
         */
        protected Concert() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Concert(String id, String title) {
            super(id, title);
        }
    }

    /**
     * Another type of {@link Event}.
     */
    @Entity(name = "Fair")
    public static class Fair extends Event {
        /**
         * For Hibernate.
         */
        protected Fair() {
        }

        /**
         * Creates a new entity.
         *
         * @param id    Assigned by the application.
         * @param title The source of the slug.
         */
        public Fair(String id, String title) {
            super(id, title);
        }
    }

    /**
     * The slug of a volume is part of the slugs of its chapters, and each has another name for it.
     */
    @Entity(name = "Volume")
    @Table(name = "volumes")
    @EntityListeners(SlugListener.class)
    public static class Volume implements ISluggable, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The source of the slug, and thereby of the slugs of its chapters.
         */
        @SlugSource
        private String name;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String handle;

        /**
         * For Hibernate.
         */
        protected Volume() {
        }

        /**
         * Creates a new entity.
         *
         * @param id   Assigned by the application.
         * @param name The source of the slug.
         */
        public Volume(String id, String name) {
            this.id = id;
            this.name = name;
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

        /**
         * Reads the name.
         *
         * @return The name.
         */
        public String getName() {
            return name;
        }

        /**
         * Changes the name.
         *
         * @param name The new value.
         */
        public void setName(String name) {
            this.name = name;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getName());
        }
    }

    /**
     * Built from the slug of a {@link Volume}. Unique per locale only.
     */
    @Entity(name = "Chapter")
    @Table(name = "chapters",
        uniqueConstraints = @UniqueConstraint(columnNames = {"locale", "anchor"}))
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"volume.handle", "title"})
    public static class Chapter implements ISluggable, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String code;

        /**
         * Part of the unique constraint.
         */
        private String locale;

        /**
         * The related entity whose slug is part of this one.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Volume volume;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(nullable = false)
        private String anchor;

        /**
         * For Hibernate.
         */
        protected Chapter() {
        }

        /**
         * Creates a new entity.
         *
         * @param code   Assigned by the application.
         * @param locale Part of a unique constraint.
         * @param volume The related entity whose slug is part of this one.
         * @param title  The source of the slug.
         */
        public Chapter(String code, String locale, Volume volume, String title) {
            this.code = code;
            this.locale = locale;
            this.volume = volume;
            this.title = title;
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

        /**
         * Reads the locale.
         *
         * @return The locale.
         */
        public String getLocale() {
            return locale;
        }

        /**
         * Reads the volume.
         *
         * @return The volume.
         */
        public Volume getVolume() {
            return volume;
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
         * Reads the anchor.
         *
         * @return The anchor.
         */
        public String getAnchor() {
            return anchor;
        }

        /**
         * Changes the anchor.
         *
         * @param anchor The new value.
         */
        public void setAnchor(String anchor) {
            this.anchor = anchor;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getLocale(), getVolume(), getTitle());
        }
    }

    /**
     * A composite identifier.
     */
    @Embeddable
    public static class ShelfMark implements Serializable {
        /**
         * The first part.
         */
        private String room;

        /**
         * The second part.
         */
        private int number;

        /**
         * For Hibernate.
         */
        protected ShelfMark() {
        }

        /**
         * Creates a new entity.
         *
         * @param room   The first part.
         * @param number The second part.
         */
        public ShelfMark(String room, int number) {
            this.room = room;
            this.number = number;
        }

        /**
         * Reads the room.
         *
         * @return The room.
         */
        public String getRoom() {
            return room;
        }

        /**
         * Reads the number.
         *
         * @return The number.
         */
        public int getNumber() {
            return number;
        }

        /**
         * Compares both parts.
         *
         * @param other The object to compare with.
         * @return True for an equal identifier.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof ShelfMark mark && number == mark.number && Objects.equals(room, mark.room);
        }

        /**
         * Hashes both parts.
         *
         * @return The hash code.
         */
        @Override
        public int hashCode() {
            return Objects.hash(room, number);
        }

        /**
         * Shows both parts, so that the library can order identifiers by their text.
         *
         * @return The text.
         */
        @Override
        public String toString() {
            return room + "-" + number;
        }
    }

    /**
     * The composite identifier is one property.
     */
    @Entity(name = "Loan")
    @Table(name = "volumes_on_loan")
    @EntityListeners(SlugListener.class)
    public static class Loan implements Permalinked, Valued {
        /**
         * The identifier, assigned by the application.
         */
        @EmbeddedId
        private ShelfMark shelfMark;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Loan() {
        }

        /**
         * Creates a new entity.
         *
         * @param shelfMark Assigned by the application.
         * @param title     The source of the slug.
         */
        public Loan(ShelfMark shelfMark, String title) {
            this.shelfMark = shelfMark;
            this.title = title;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public ShelfMark getShelfMark() {
            return shelfMark;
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

        /**
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(getShelfMark(), getTitle());
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * The composite identifier is spread over the properties of the entity.
     */
    @Entity(name = "Seat")
    @Table(name = "seats")
    @IdClass(ShelfMark.class)
    @EntityListeners(SlugListener.class)
    public static class Seat implements Permalinked, Valued {
        /**
         * The first part of the identifier.
         */
        @Id
        private String room;

        /**
         * The second part of the identifier.
         */
        @Id
        private int number;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Seat() {
        }

        /**
         * Creates a new entity.
         *
         * @param room   The first part.
         * @param number The second part.
         * @param title  The source of the slug.
         */
        public Seat(String room, int number, String title) {
            this.room = room;
            this.number = number;
            this.title = title;
        }

        /**
         * Reads the room.
         *
         * @return The room.
         */
        public String getRoom() {
            return room;
        }

        /**
         * Reads the number.
         *
         * @return The number.
         */
        public int getNumber() {
            return number;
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

        /**
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(getTitle());
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * A composite identifier with a part that is called "id".
     */
    public static class TenantKey implements Serializable {
        /**
         * The first part.
         */
        private String tenant;

        /**
         * The second part. It does not identify anything on its own.
         */
        private long id;

        /**
         * For Hibernate.
         */
        protected TenantKey() {
        }

        /**
         * Creates an identifier.
         *
         * @param tenant The first part.
         * @param id     The second part.
         */
        public TenantKey(String tenant, long id) {
            this.tenant = tenant;
            this.id = id;
        }

        /**
         * Compares both parts.
         *
         * @param other The object to compare with.
         * @return True if it is an identifier with the same parts.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof TenantKey key && id == key.id && Objects.equals(tenant, key.tenant);
        }

        /**
         * Combines both parts.
         *
         * @return The hash code.
         */
        @Override
        public int hashCode() {
            return Objects.hash(tenant, id);
        }
    }

    /**
     * One part of the composite identifier is called "id".
     */
    @Entity(name = "Invitation")
    @Table(name = "invitations")
    @IdClass(TenantKey.class)
    @EntityListeners(SlugListener.class)
    public static class Invitation implements Permalinked, Valued {
        /**
         * The first part of the identifier.
         */
        @Id
        private String tenant;

        /**
         * The second part of the identifier.
         */
        @Id
        private long id;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Invitation() {
        }

        /**
         * Creates a new entity.
         *
         * @param tenant The first part of the identifier.
         * @param id     The second part of the identifier.
         * @param title  The source of the slug.
         */
        public Invitation(String tenant, long id, String title) {
            this.tenant = tenant;
            this.id = id;
            this.title = title;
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
         * Reads the permalink.
         *
         * @return The permalink.
         */
        @Override
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(tenant, id, title);
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * Built from a value that the database computes.
     */
    @Entity(name = "Parcel")
    @Table(name = "parcels")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"title", "size"})
    public static class Parcel implements ISluggable, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * The first part of the slug.
         */
        private String title;

        /**
         * Decides about the size.
         */
        private int weight;

        /**
         * The second part of the slug. Hibernate reads it together with the entity.
         */
        @Formula("case when weight > 10 then 'large' else 'small' end")
        private String size;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Parcel() {
        }

        /**
         * Creates a new entity.
         *
         * @param id     Assigned by the application.
         * @param title  The first part of the slug.
         * @param weight Decides about the size.
         */
        public Parcel(String id, String title, int weight) {
            this.id = id;
            this.title = title;
            this.weight = weight;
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
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(id, title, weight);
        }
    }

    /**
     * An identifier that is not called "id", next to an ordinary property of that name.
     */
    @Entity
    @Table(name = "coupons")
    @EntityListeners(SlugListener.class)
    public static class Coupon implements Permalinked, Valued {
        /**
         * Assigned by the application.
         */
        @Id
        private String code;

        /**
         * The source of the slug.
         */
        @SlugSource
        private String title;

        /**
         * Has nothing to do with the identifier.
         */
        private int id;

        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate.
         */
        protected Coupon() {
        }

        /**
         * Creates a new entity.
         *
         * @param code  Assigned by the application.
         * @param title The source of the slug.
         */
        public Coupon(String code, String title) {
            this.code = code;
            this.title = title;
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
        public String getPermalink() {
            return permalink;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(title, id);
        }

        /**
         * Assigns a slug by hand.
         *
         * @param permalink The slug.
         */
        @Override
        public void setPermalink(String permalink) {
            this.permalink = permalink;
        }
    }

    /**
     * Shares the listener with other entities, but has nothing to do with slugs.
     */
    @Entity(name = "Counter")
    @Table(name = "counters")
    @EntityListeners(SlugListener.class)
    public static class Counter {
        /**
         * Assigned by the application.
         */
        @Id
        private String id;

        /**
         * For Hibernate.
         */
        protected Counter() {
        }

        /**
         * Creates a new entity.
         *
         * @param id Assigned by the application.
         */
        public Counter(String id) {
            this.id = id;
        }

        /**
         * Reads the identifier.
         *
         * @return The identifier.
         */
        public String getId() {
            return id;
        }
    }
}
