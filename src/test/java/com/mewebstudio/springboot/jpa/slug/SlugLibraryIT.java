package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Article;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.AssignedPost;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Author;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Book;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Car;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Contract;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Edition;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.EditionFormat;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Essay;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Guide;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Invoice;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Leaflet;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Lease;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Letter;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Listing;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Magazine;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.NotifyingPost;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Page;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Painting;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Photo;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Post;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Sculpture;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Tariff;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Slugged;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Ticket;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Translation;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Truck;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Video;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Session;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Savepoint;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs the library in a Spring Boot context against PostgreSQL, with the listener declared exactly as the README
 * documents. Proves how slugs are generated, kept and made unique without the cascade.
 */
@SpringBootTest(classes = SlugTestApplication.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SlugLibraryIT extends SlugIntegrationTest {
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
    SlugLibraryIT(
        EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc, SlugAutoConfiguration slugConfiguration
    ) {
        super(entityManagerFactory, jdbc);
        this.slugConfiguration = slugConfiguration;
    }

    /**
     * Sets a savepoint, runs some code, and rolls the database back to the savepoint. The persistence context does not
     * notice that.
     *
     * @param block The code.
     */
    private void undoing(Runnable block) {
        Session session = entityManager.unwrap(Session.class);
        Savepoint savepoint = session.doReturningWork(Connection::setSavepoint);
        block.run();
        session.doWork(connection -> connection.rollback(savepoint));
    }

    @Test
    @DisplayName("generates the slug on insert with a database-generated id")
    void generatesSlugOnInsertWithDatabaseGeneratedId() {
        Post post = persist(new Post("Hello World"));

        assertThat(post.getId()).isNotNull();
        assertThat(storedSlug(post)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("adds a numeric suffix to duplicates")
    void addsNumericSuffixToDuplicates() {
        List<String> slugs = Stream.generate(() -> storedSlug(persist(new Post("Hello World")))).limit(3).toList();

        assertThat(slugs).containsExactly("hello-world", "hello-world-2", "hello-world-3");
    }

    @Test
    @DisplayName("keeps a preset slug on insert when the database generates the id")
    void keepsPresetSlugOnInsertWithDatabaseGeneratedId() {
        Post post = persist(new Post("Hello World", "my-slug"));

        assertThat(storedSlug(post)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("keeps a preset slug on insert when the application assigns the id")
    void keepsPresetSlugOnInsertWithAssignedId() {
        AssignedPost post = persist(new AssignedPost("a-1", "Hello World", "my-slug"));

        assertThat(storedSlug(post)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("treats an empty slug as missing")
    void treatsEmptySlugAsMissing() {
        Post post = persist(new Post("Hello World", ""));

        assertThat(storedSlug(post)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("keeps a preset slug when a later update does not touch the source")
    void keepsPresetSlugWhenUpdateDoesNotTouchSource() {
        Post post = persist(new Post("Hello World", "my-slug"));

        update(Post.class, post.getId(), it -> it.setNote("changed"));

        assertThat(storedSlug(post)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("keeps a suffixed slug when a later update does not touch the source")
    void keepsSuffixedSlugWhenUpdateDoesNotTouchSource() {
        Post first = persist(new Post("Hello World"));
        Post second = persist(new Post("Hello World"));
        jdbc.update("delete from posts where id = ?", first.getId());

        update(Post.class, second.getId(), it -> it.setNote("changed"));

        assertThat(storedSlug(second)).isEqualTo("hello-world-2");
    }

    @Test
    @DisplayName("regenerates the slug when the source changes")
    void regeneratesSlugWhenSourceChanges() {
        Post post = persist(new Post("Hello World"));

        update(Post.class, post.getId(), it -> it.setTitle("Goodbye World"));

        assertThat(storedSlug(post)).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("regenerates a suffixed slug when the source changes")
    void regeneratesSuffixedSlugWhenSourceChanges() {
        persist(new Post("Hello World"));
        Post post = persist(new Post("Hello World"));

        update(Post.class, post.getId(), it -> it.setTitle("Goodbye World"));

        assertThat(storedSlug(post)).isEqualTo("goodbye-world");
    }

    @ParameterizedTest
    @ValueSource(strings = {"my-slug", "hello-world-tour", "hello-world-1000001"})
    @DisplayName("keeps a manual slug when the source changes")
    void keepsManualSlugWhenSourceChanges(String slug) {
        Post preset = persist(new Post("Hello World", slug));
        update(Post.class, preset.getId(), it -> it.setTitle("Goodbye World"));
        assertThat(storedSlug(preset)).isEqualTo(slug);

        Post assignedLater = persist(new Post("Hello World"));
        update(Post.class, preset.getId(), it -> it.setSlug("free-the-slug"));
        update(Post.class, assignedLater.getId(), it -> it.setSlug(slug));
        update(Post.class, assignedLater.getId(), it -> it.setTitle("Goodbye World"));
        assertThat(storedSlug(assignedLater)).isEqualTo(slug);
    }

    @Test
    @DisplayName("does not collide with its own slug when the source changes to an equivalent value")
    void doesNotCollideWithOwnSlugForEquivalentSource() {
        Post post = persist(new Post("Hello World"));

        update(Post.class, post.getId(), it -> it.setTitle("Hello, World!"));

        assertThat(storedSlug(post)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("keeps a slug assigned in the same update as the source")
    void keepsSlugAssignedInSameUpdateAsSource() {
        Post post = persist(new Post("Hello World"));

        update(Post.class, post.getId(), it -> {
            it.setTitle("Goodbye World");
            it.setSlug("my-slug");
        });

        assertThat(storedSlug(post)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("regenerates the slug after it has been cleared")
    void regeneratesSlugAfterItHasBeenCleared() {
        Post post = persist(new Post("Hello World", "my-slug"));

        update(Post.class, post.getId(), it -> it.setSlug(null));

        assertThat(storedSlug(post)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("follows a source change made before the first flush")
    void followsSourceChangeMadeBeforeFirstFlush() {
        AssignedPost post = inTransaction(() -> {
            AssignedPost created = new AssignedPost("a-1", "Hello World");
            entityManager.persist(created);
            created.setTitle("Goodbye World");
            return created;
        });

        assertThat(storedSlug(post)).isEqualTo("goodbye-world");
    }

    /**
     * Hibernate calls the listener before such a query, although it then writes nothing.
     */
    @Test
    @DisplayName("follows a source change made after a query that did not need a flush")
    void followsSourceChangeMadeAfterAQuery() {
        Post post = persist(new Post("Hello World"));

        inTransaction(() -> {
            Post managed = entityManager.find(Post.class, post.getId());
            managed.setTitle("First");
            entityManager.createQuery("select count(c) from Category c").getSingleResult();
            managed.setTitle("Second");
        });

        assertThat(storedSlug(post)).isEqualTo("second");
    }

    @Test
    @DisplayName("keeps a slug that differs only in case from the one generated before a query without a flush")
    void keepsASlugThatDiffersOnlyInCase() {
        Post post = persist(new Post("Hello World"));

        inTransaction(() -> {
            Post managed = entityManager.find(Post.class, post.getId());
            managed.setTitle("New Title");
            entityManager.createQuery("select count(c) from Category c").getSingleResult();
            assertThat(managed.getSlug()).isEqualTo("new-title");
            managed.setSlug("NEW-TITLE");
        });

        assertThat(storedSlug(post)).isEqualTo("NEW-TITLE");
    }

    @Test
    @DisplayName("follows a source change merged from a detached entity")
    void followsSourceChangeMergedFromDetachedEntity() {
        Post post = persist(new Post("Hello World"));

        post.setTitle("Goodbye World");
        inTransaction(() -> entityManager.merge(post));

        assertThat(storedSlug(post)).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("works with an application-managed EntityManager")
    void worksWithApplicationManagedEntityManager() {
        AssignedPost generated = persist(new AssignedPost("a-1", "Hello World"));
        AssignedPost untouched = persist(new AssignedPost("a-2", "Untouched", "my-slug"));
        try (EntityManager own = entityManagerFactory.createEntityManager()) {
            own.getTransaction().begin();
            own.find(AssignedPost.class, generated.getId()).setTitle("Goodbye World");
            own.find(AssignedPost.class, untouched.getId()).setSlug("my-second-slug");
            own.persist(new AssignedPost("a-3", "New", "my-third-slug"));
            own.getTransaction().commit();
        }

        assertThat(storedSlug(generated)).isEqualTo("goodbye-world");
        assertThat(storedSlug(untouched)).isEqualTo("my-second-slug");
        assertThat(storedSlug(new AssignedPost("a-3"))).isEqualTo("my-third-slug");
    }

    @Test
    @DisplayName("finalizes a draft with its database-generated reference in the same transaction")
    void finalizesDraftWithDatabaseGeneratedReference() {
        Listing listing = inTransaction(() -> {
            Listing draft = new Listing("Phone Case", "draft-1");
            entityManager.persist(draft);
            entityManager.flush();
            assertThat(draft.getSlug()).isEqualTo("draft-1");
            draft.setSlug(SlugUtil.generate(draft.getTitle() + " " + draft.getReferenceNumber()));
            return draft;
        });

        assertThat(listing.getReferenceNumber()).isPositive();
        assertThat(storedSlug(listing)).isEqualTo("phone-case-" + listing.getReferenceNumber());

        update(Listing.class, listing.getId(), it -> it.setSlug("my-slug"));
        update(Listing.class, listing.getId(), it -> it.setNote("changed"));

        assertThat(storedSlug(listing)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("a reference issued by the insert does not count as a source change")
    void referenceIssuedByInsertIsNotASourceChange() {
        Listing listing = inTransaction(() -> {
            Listing created = new Listing("Hello World", "my-slug");
            entityManager.persist(created);
            entityManager.flush();
            created.setNote("changed");
            return created;
        });

        assertThat(listing.getReferenceNumber()).isPositive();
        assertThat(storedSlug(listing)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("finalizes a draft by clearing its slug once the reference is known")
    void finalizesDraftByClearingItsSlug() {
        Listing listing = inTransaction(() -> {
            Listing draft = new Listing("Phone Case", "draft-1");
            entityManager.persist(draft);
            entityManager.flush();
            draft.setSlug(null);
            return draft;
        });

        assertThat(storedSlug(listing)).isEqualTo("phone-case-" + listing.getReferenceNumber());

        update(Listing.class, listing.getId(), it -> it.setTitle("Charger"));

        assertThat(storedSlug(listing)).isEqualTo("charger-" + listing.getReferenceNumber());
    }

    @Test
    @DisplayName("includes numbers and enums in a composite source")
    void includesNumbersAndEnumsInCompositeSource() {
        assertThat(storedSlug(persist(new Edition("Hello World", 42L, EditionFormat.EBOOK))))
            .isEqualTo("hello-world-42-ebook");
        assertThat(storedSlug(persist(new Edition("Hello World")))).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("accepts a numeric field-level source")
    void acceptsNumericFieldLevelSource() {
        assertThat(storedSlug(persist(new Ticket(1001)))).isEqualTo("1001");
    }

    @Test
    @DisplayName("drops non-ASCII letters with the default generator")
    void dropsNonAsciiLettersWithTheDefaultGenerator() {
        assertThat(storedSlug(persist(new Post("Şarj Cihazları")))).isEqualTo("arj-cihazlar");
    }

    @Test
    @DisplayName("scopes uniqueness to a composite unique constraint")
    void scopesUniquenessToCompositeUniqueConstraint() {
        assertThat(storedSlug(persist(new Translation("en", "Hello World")))).isEqualTo("hello-world");
        assertThat(storedSlug(persist(new Translation("tr", "Hello World")))).isEqualTo("hello-world");
        assertThat(storedSlug(persist(new Translation("en", "Hello World")))).isEqualTo("hello-world-2");
    }

    @Test
    @DisplayName("finds the slug in a column that is not named after its property")
    void findsTheSlugInAColumnThatIsNotNamedAfterItsProperty() {
        Category category = persist(new Category("Tech"));
        List<Guide> guides =
            Stream.of("en", "tr", "en").map(it -> persist(new Guide(it, category, "News"))).toList();

        assertThat(guides.stream().map(this::storedSlug)).containsExactly("tech-news", "tech-news", "tech-news-2");
        assertThat(slugConfiguration.slugExists(Guide.class, "tech-news", null)).isTrue();
        assertThat(slugConfiguration.slugExists(Guide.class, "tech-news", null, Map.of("locale", "de"))).isFalse();

        update(Guide.class, guides.get(2).getId(), it -> it.setTitle("Briefs"));
        assertThat(storedSlug(guides.get(2))).isEqualTo("tech-briefs");
    }

    @Test
    @DisplayName("slugExists reports existing slugs and excludes the entity itself")
    void slugExistsReportsExistingSlugsAndExcludesTheEntity() {
        Post post = persist(new Post("Hello World"));

        assertThat(slugConfiguration.slugExists(Post.class, "Hello-World", null)).isTrue();
        assertThat(slugConfiguration.slugExists(Post.class, "hello-world", post.getId())).isFalse();
        assertThat(slugConfiguration.slugExists(Post.class, "other", null)).isFalse();
        assertThat(slugConfiguration.slugExists(Post.class, " ", null)).isFalse();
    }

    @Test
    @DisplayName("slugExists propagates a query that cannot be built")
    void slugExistsPropagatesQueryThatCannotBeBuilt() {
        assertThatThrownBy(() -> slugConfiguration.slugExists(String.class, "hello-world", null))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("slugExists propagates database errors to the caller of persist")
    void slugExistsPropagatesDatabaseErrors() {
        jdbc.execute("alter table posts rename to posts_away");
        try {
            assertThatThrownBy(() -> slugConfiguration.slugExists(Post.class, "hello-world", null))
                .hasStackTraceContaining("relation \"posts\" does not exist");
            assertThatThrownBy(() -> persist(new Post("Hello World")))
                .isInstanceOf(SlugOperationException.class)
                .hasStackTraceContaining("relation \"posts\" does not exist");
        } finally {
            jdbc.execute("alter table posts_away rename to posts");
        }
    }

    @Test
    @DisplayName("moving an entity to another related entity regenerates its slug")
    void movingEntityToAnotherRelatedEntityRegeneratesSlug() {
        Article article = persist(new Article(persist(new Category("Tech")), "News"));
        Category food = persist(new Category("Food"));

        update(Article.class, article.getId(),
            it -> it.setCategory(entityManager.getReference(Category.class, food.getId())));

        assertThat(storedSlug(article)).isEqualTo("food-news");
    }

    @Test
    @DisplayName("gives entities with the same source different slugs within one transaction")
    void givesSameSourceDifferentSlugsWithinOneTransaction() {
        List<AssignedPost> posts = IntStream.range(0, 3)
            .mapToObj(i -> new AssignedPost("a-" + i, "Hello World"))
            .toList();

        inTransaction(() -> posts.forEach(entityManager::persist));

        assertThat(posts.stream().map(this::storedSlug))
            .containsExactly("hello-world", "hello-world-2", "hello-world-3");
    }

    @Test
    @DisplayName("does not generate a slug that a new entity in the same transaction was given by hand")
    void doesNotGenerateASlugThatWasGivenByHandInTheSameTransaction() {
        AssignedPost manual = new AssignedPost("a-1", "Other", "hello-world");
        AssignedPost generated = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> Stream.of(manual, generated).forEach(entityManager::persist));

        assertThat(Stream.of(manual, generated).map(this::storedSlug))
            .containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("gives entities changed to the same source different slugs within one flush")
    void givesEntitiesChangedToTheSameSourceDifferentSlugs() {
        List<AssignedPost> posts = IntStream.range(0, 2)
            .mapToObj(i -> persist(new AssignedPost("a-" + i, "Post " + i)))
            .toList();

        inTransaction(() -> posts.forEach(
            it -> entityManager.find(AssignedPost.class, it.getId()).setTitle("Hello World")));

        assertThat(posts.stream().map(this::storedSlug))
            .containsExactlyInAnyOrder("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("an entity does not compete with itself after the persistence context was cleared")
    void entityDoesNotCompeteWithItselfAfterTheContextWasCleared() {
        inTransaction(() -> {
            entityManager.persist(new AssignedPost("a-1", "Hello World"));
            entityManager.flush();
            entityManager.clear();
            entityManager.find(AssignedPost.class, "a-1").setSlug(null);
        });

        assertThat(storedSlug(new AssignedPost("a-1"))).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("forgets the slugs of a transaction that was rolled back")
    void forgetsTheSlugsOfARolledBackTransaction() {
        // Same thread, another id, and still referenced: only the end of the transaction can free its slug
        AssignedPost rolledBack = new AssignedPost("a-1", "Hello World");
        transaction.executeWithoutResult(status -> {
            entityManager.persist(rolledBack);
            status.setRollbackOnly();
        });

        assertThat(storedSlug(persist(new AssignedPost("a-2", "Hello World")))).isEqualTo("hello-world");
        assertThat(rolledBack.getSlug()).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("forgets the slug of an insert that was discarded")
    void forgetsTheSlugOfAnInsertThatWasDiscarded() {
        AssignedPost discarded = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            entityManager.persist(discarded);
            entityManager.clear();
            entityManager.persist(second);
        });

        assertThat(discarded.getSlug()).isEqualTo("hello-world");
        assertThat(storedSlug(second)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("forgets the slug of a merged entity that was discarded")
    void forgetsTheSlugOfAMergedEntityThatWasDiscarded() {
        AssignedPost discarded = inTransaction(() -> {
            AssignedPost merged = entityManager.merge(new AssignedPost("a-1", "Hello World"));
            entityManager.clear();
            entityManager.persist(new AssignedPost("a-2", "Hello World"));
            return merged;
        });

        assertThat(discarded.getSlug()).isEqualTo("hello-world");
        assertThat(storedSlug(new AssignedPost("a-2"))).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("forgets the slug of an update that was discarded")
    void forgetsTheSlugOfAnUpdateThatWasDiscarded() {
        AssignedPost post = persist(new AssignedPost("a-1", "Hello World"));

        AssignedPost discarded = inTransaction(() -> {
            AssignedPost managed = entityManager.find(AssignedPost.class, post.getId());
            managed.setTitle("Goodbye World");
            // Hibernate calls the listener, and then writes nothing
            entityManager.createQuery("select count(c) from Category c").getSingleResult();
            entityManager.clear();
            entityManager.persist(new AssignedPost("a-2", "Goodbye World"));
            return managed;
        });

        assertThat(discarded.getSlug()).isEqualTo("goodbye-world");
        assertThat(Stream.of(post, new AssignedPost("a-2")).map(this::storedSlug))
            .containsExactly("hello-world", "goodbye-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("forgets the slugs of a savepoint that was rolled back")
    void forgetsTheSlugsOfARolledBackSavepoint(boolean isWritten) {
        AssignedPost discarded = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            undoing(() -> {
                entityManager.persist(discarded);
                if (isWritten) entityManager.flush();
            });
            entityManager.clear();
            entityManager.persist(second);
        });

        assertThat(discarded.getSlug()).isEqualTo("hello-world");
        assertThat(storedSlug(second)).isEqualTo("hello-world");
    }

    /**
     * Without a call of {@code clear()}, Hibernate still inserts the entity at the end of the transaction.
     */
    @Test
    @DisplayName("reserves the slug of an insert that is still queued after the rollback to a savepoint")
    void reservesTheSlugOfAnInsertThatIsStillQueued() {
        List<AssignedPost> posts = IntStream.range(0, 2)
            .mapToObj(i -> new AssignedPost("a-" + i, "Hello World"))
            .toList();

        inTransaction(() -> {
            undoing(() -> entityManager.persist(posts.get(0)));
            entityManager.persist(posts.get(1));
        });

        assertThat(posts.stream().map(this::storedSlug)).containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("gives an entity another slug if it is saved again after its own one was taken")
    void givesAnEntityAnotherSlugIfItIsSavedAgain() {
        AssignedPost discarded = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            entityManager.persist(discarded);
            entityManager.clear();
            entityManager.persist(second);
            entityManager.persist(discarded);
        });

        assertThat(Stream.of(discarded, second).map(this::storedSlug))
            .containsExactly("hello-world-2", "hello-world");
    }

    @Test
    @DisplayName("takes the slug of a discarded entity as assigned if the entity is merged")
    void takesTheSlugOfADiscardedEntityAsAssignedIfMerged() {
        AssignedPost discarded = new AssignedPost("a-1", "Hello World");

        assertThatThrownBy(() -> inTransaction(() -> {
            entityManager.persist(discarded);
            entityManager.clear();
            entityManager.persist(new AssignedPost("a-2", "Hello World"));
            entityManager.merge(discarded);
        })).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("keeps a generated slug reserved that was replaced before it was written")
    void keepsAGeneratedSlugReservedThatWasReplaced() {
        AssignedPost post = persist(new AssignedPost("a-1", "Hello World"));

        inTransaction(() -> {
            AssignedPost managed = entityManager.find(AssignedPost.class, post.getId());
            managed.setTitle("First");
            entityManager.createQuery("select count(c) from Category c").getSingleResult();
            managed.setTitle("Second");
            entityManager.flush();
            entityManager.persist(new AssignedPost("a-2", "First"));
        });

        assertThat(Stream.of(post, new AssignedPost("a-2")).map(this::storedSlug))
            .containsExactly("second", "first-2");
    }

    @Test
    @DisplayName("keeps a slug of the application if the entity is saved again")
    void keepsASlugOfTheApplicationIfTheEntityIsSavedAgain() {
        AssignedPost post = new AssignedPost("a-1", "Hello World", "my-slug");

        inTransaction(() -> {
            entityManager.persist(post);
            entityManager.clear();
            entityManager.persist(post);
        });

        assertThat(storedSlug(post)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("forgets the slug of an insert if its EntityManager is closed")
    void forgetsTheSlugOfAnInsertIfItsEntityManagerIsClosed() {
        AssignedPost lost = new AssignedPost("a-1", "Hello World");
        AssignedPost post = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            try (EntityManager own = entityManagerFactory.createEntityManager()) {
                own.persist(lost);
            }
            entityManager.persist(post);
        });

        assertThat(Stream.of(lost, post).map(AssignedPost::getSlug)).containsExactly("hello-world", "hello-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("reserves the slug of an entity that saves others in its callback")
    void reservesTheSlugOfAnEntityThatSavesOthers(boolean isSameEntityManager) {
        NotifyingPost first = new NotifyingPost("n-0", "Hello World");
        NotifyingPost second = new NotifyingPost("n-1", "Hello World");
        NotifyingPost third = new NotifyingPost("n-2", "Hello World");

        try (EntityManager own = entityManagerFactory.createEntityManager()) {
            EntityManager other = isSameEntityManager ? entityManager : own;
            first.setBeforeInsert(
                () -> Stream.of(new NotifyingPost("n-3", "Notice"), second).forEach(other::persist));
            own.getTransaction().begin();
            inTransaction(() -> {
                Stream.of(first, third).forEach(entityManager::persist);
                assertThat(Stream.of(second, third).map(NotifyingPost::getSlug))
                    .containsExactly("hello-world-2", "hello-world-3");

                third.setSlug(null);
                entityManager.clear();
                entityManager.persist(third);
            });
            own.getTransaction().commit();
        }

        assertThat(Stream.of(first, third).map(NotifyingPost::getSlug))
            .containsExactly("hello-world", "hello-world");
    }

    @Test
    @DisplayName("reserves the slug of an insert that another EntityManager has queued")
    void reservesTheSlugOfAnInsertThatAnotherEntityManagerHasQueued() {
        AssignedPost first = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        try (EntityManager own = entityManagerFactory.createEntityManager()) {
            own.getTransaction().begin();
            inTransaction(() -> {
                own.persist(first);
                entityManager.persist(second);
                entityManager.clear();
                entityManager.persist(second);
            });
            own.getTransaction().commit();
        }

        assertThat(Stream.of(first, second).map(this::storedSlug))
            .containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("reserves the slug of a queued insert even if the entity changes afterwards")
    void reservesTheSlugOfAQueuedInsert() {
        AssignedPost first = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            entityManager.persist(first);
            first.setSlug("other");
            entityManager.persist(second);
        });

        assertThat(Stream.of(first, second).map(this::storedSlug)).containsExactly("other", "hello-world-2");
    }

    @Test
    @DisplayName("releases the slug that was written even if the entity has another one by then")
    void releasesTheSlugThatWasWritten() {
        AssignedPost first = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            entityManager.persist(first);
            first.setSlug("other");
            // Inserts the row with the generated slug, and then updates it
            entityManager.flush();
            entityManager.persist(second);
        });

        assertThat(Stream.of(first, second).map(this::storedSlug)).containsExactly("other", "hello-world");
    }

    @Test
    @DisplayName("releases a slug once the row has been written with another one")
    void releasesASlugOnceTheRowHasBeenWrittenWithAnotherOne() {
        AssignedPost first = new AssignedPost("a-1", "Hello World");
        AssignedPost second = new AssignedPost("a-2", "Hello World");

        inTransaction(() -> {
            entityManager.persist(first);
            entityManager.flush();
            first.setSlug("other");
            entityManager.flush();
            entityManager.persist(second);
        });

        assertThat(Stream.of(first, second).map(this::storedSlug)).containsExactly("other", "hello-world");
    }

    /**
     * Saves entities and reads their slugs.
     *
     * @param oneTransaction Whether all of them are saved in the same transaction, or each in its own.
     * @param entities       The entities.
     * @return The stored slugs in the same order.
     */
    private List<String> slugsOf(boolean oneTransaction, Slugged... entities) {
        List<Slugged> list = List.of(entities);
        if (oneTransaction) {
            inTransaction(() -> list.forEach(entityManager::persist));
        } else {
            list.forEach(this::persist);
        }
        return list.stream().map(this::storedSlug).toList();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("shares slugs between the subclasses of a single table")
    void sharesSlugsBetweenTheSubclassesOfASingleTable(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction, new Book("p-1", "Hello World"), new Magazine("p-2", "Hello World")))
            .containsExactly("hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("shares slugs between subclasses that map the same columns on their own")
    void sharesSlugsBetweenSubclassesThatMapTheSameColumns(boolean oneTransaction) {
        List<String> slugs = slugsOf(oneTransaction,
            new Photo("m-1", "en", "Hello World"),
            new Video("m-2", "en", "Hello World"),
            new Video("m-3", "tr", "Hello World"));

        assertThat(slugs).containsExactly("hello-world", "hello-world-2", "hello-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("shares slugs between joined subclasses")
    void sharesSlugsBetweenJoinedSubclasses(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction, new Car("v-1", "Hello World"), new Truck("v-2", "Hello World")))
            .containsExactly("hello-world", "hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("keeps slugs of entities with a mapped superclass apart")
    void keepsSlugsOfEntitiesWithAMappedSuperclassApart(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction, new Painting("e-1", "Hello World"), new Sculpture("e-2", "Hello World")))
            .containsExactly("hello-world", "hello-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("keeps slugs of subclasses with a table per class apart")
    void keepsSlugsOfSubclassesWithATablePerClassApart(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction, new Invoice("d-1", "Hello World"), new Letter("d-2", "Hello World")))
            .containsExactly("hello-world", "hello-world");
        assertThat(storedSlug(persist(new Letter("d-3", "Hello World")))).isEqualTo("hello-world-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("keeps slugs of a parent entity and its subclass with a table per class apart")
    void keepsSlugsOfAParentEntityAndItsSubclassApart(boolean oneTransaction) {
        List<String> slugs = slugsOf(oneTransaction,
            new Contract("c-1", "Parent First"),
            new Lease("c-2", "Parent First"),
            new Lease("c-3", "Child First"),
            new Contract("c-4", "Child First"),
            new Contract("c-5", "Child First"));

        assertThat(slugs)
            .containsExactly("parent-first", "parent-first", "child-first", "child-first", "child-first-2");
    }

    @Test
    @DisplayName("slugExists looks into the tables of all subclasses")
    void slugExistsLooksIntoTheTablesOfAllSubclasses() {
        persist(new Lease("c-1", "Hello World"));

        assertThat(slugConfiguration.slugExists(Contract.class, "hello-world", null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("compares the values of a unique constraint like the database")
    void comparesTheValuesOfAUniqueConstraintLikeTheDatabase(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction,
            new Tariff("t-0", new BigDecimal("1.0"), "Hello World"),
            new Tariff("t-1", new BigDecimal("1.00"), "Hello World"),
            new Tariff("t-2", new BigDecimal("1.5"), "Hello World")))
            .containsExactly("hello-world", "hello-world-2", "hello-world");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("honors a unique slug that is declared on the getter")
    void honorsAUniqueSlugThatIsDeclaredOnTheGetter(boolean oneTransaction) {
        assertThat(slugsOf(oneTransaction,
            new Leaflet("l-1", "en", "Hello World"), new Leaflet("l-2", "tr", "Hello World")))
            .containsExactly("hello-world", "hello-world-2");
    }

    @Test
    @DisplayName("follows the source of an entity that is mapped on its getters")
    void followsTheSourceWithPropertyAccess() {
        Leaflet leaflet = persist(new Leaflet("l-1", "en", "Hello World"));

        update(Leaflet.class, "l-1", it -> {
            it.setLocale("tr");
            it.setTitle("Goodbye World");
        });

        assertThat(storedSlug(leaflet)).isEqualTo("goodbye-world");
    }

    @Test
    @DisplayName("reads a field without a getter through a lazy association")
    void readsAFieldWithoutAGetterThroughALazyAssociation() {
        Author author = persist(new Author("Jane Doe"));

        Essay essay = inTransaction(() -> {
            Essay created = new Essay(entityManager.getReference(Author.class, author.getId()), "Notes");
            entityManager.persist(created);
            return created;
        });

        assertThat(storedSlug(essay)).isEqualTo("jane-doe-notes");
    }

    @Test
    @DisplayName("checks every unique constraint on its own")
    void checksEveryUniqueConstraintOnItsOwn() {
        persist(new Page("p-1", "en", "one", "Hello World"));

        assertThat(storedSlug(persist(new Page("p-2", "en", "two", "Hello World")))).isEqualTo("hello-world-2");
        assertThat(storedSlug(persist(new Page("p-3", "tr", "one", "Hello World")))).isEqualTo("hello-world-2");
        // Free again: neither a "tr" page nor a page of "two" has the plain slug
        assertThat(storedSlug(persist(new Page("p-4", "tr", "two", "Hello World")))).isEqualTo("hello-world");
        assertThat(storedSlug(persist(new Page("p-5", "de", "three", "Hello World")))).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("scopes slugs within one transaction to the unique constraints")
    void scopesSlugsWithinOneTransactionToTheUniqueConstraints() {
        List<Page> pages = List.of(
            new Page("p-1", "en", "one", "Hello World"),
            new Page("p-2", "en", "two", "Hello World"),
            new Page("p-3", "de", "three", "Hello World"));

        inTransaction(() -> pages.forEach(entityManager::persist));

        assertThat(pages.stream().map(this::storedSlug))
            .containsExactly("hello-world", "hello-world-2", "hello-world");
    }

    /**
     * The race the library cannot prevent, and the retry that the README recommends for it.
     */
    @RepeatedTest(20)
    @DisplayName("a slug taken by a concurrent transaction fails at the unique constraint and succeeds on retry")
    void slugTakenByAConcurrentTransactionFailsAndSucceedsOnRetry() {
        AssignedPost first = new AssignedPost("a-1", "Hello World");
        Supplier<AssignedPost> create = () -> persist(new AssignedPost("a-2", "Hello World"));

        assertThatThrownBy(() -> inTransaction(() -> {
            AssignedPost second = new AssignedPost("a-2", "Hello World");
            entityManager.persist(second);
            assertThat(second.getSlug()).isEqualTo("hello-world");
            elsewhere(() -> persist(first));
        })).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(storedSlug(create.get())).isEqualTo("hello-world-2");
        assertThat(storedSlug(first)).isEqualTo("hello-world");
    }

    @Test
    @DisplayName("reports a violated unique constraint as it is when the insert happens at once")
    void reportsAViolatedUniqueConstraintAsItIs() {
        persist(new Post("Hello World"));

        assertThatThrownBy(() -> persist(new Post("Other", "hello-world")))
            .isInstanceOf(ConstraintViolationException.class);
    }

    @Test
    @DisplayName("follows a related entity that is changed in the same flush")
    void followsARelatedEntityChangedInTheSameFlush() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.find(Article.class, article.getId()).setTitle("Briefs");
        });

        assertThat(storedSlug(article)).isEqualTo("science-briefs");
    }

    @Test
    @DisplayName("follows a source change next to a read-only related entity")
    void followsASourceChangeNextToAReadOnlyRelatedEntity() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            Article managed = entityManager.find(Article.class, article.getId());
            entityManager.unwrap(Session.class).setReadOnly(managed.getCategory(), true);
            managed.setTitle("Briefs");
        });

        assertThat(storedSlug(article)).isEqualTo("tech-briefs");
    }

    /**
     * Hibernate's annotations say that neither the entry nor its loaded state can be null.
     */
    @Test
    @DisplayName("the last written state is unknown for unmanaged and read-only entities")
    void theLastWrittenStateIsUnknownForUnmanagedAndReadOnlyEntities() {
        Post post = persist(new Post("Hello World"));

        inTransaction(() -> {
            SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
            assertThat(EntityStates.lastWrittenState(session, post)).isNull();

            Post managed = entityManager.find(Post.class, post.getId());
            managed.setTitle("Changed");
            assertThat(EntityStates.lastWrittenState(session, managed))
                .isInstanceOfSatisfying(Post.class, it -> assertThat(it.getTitle()).isEqualTo("Hello World"));

            session.setReadOnly(managed, true);
            assertThat(EntityStates.lastWrittenState(session, managed)).isNull();
        });
    }

    @Test
    @DisplayName("leaves dependents of a related entity alone unless cascade is enabled")
    void leavesDependentsAloneUnlessCascadeIsEnabled() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        rename(category, "Science");

        assertThat(storedSlug(article)).isEqualTo("tech-news");
    }
}
