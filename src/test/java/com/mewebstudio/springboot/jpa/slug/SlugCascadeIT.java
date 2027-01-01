package com.mewebstudio.springboot.jpa.slug;

import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Article;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.ArticleTranslation;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Author;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.CascadeTestApplication;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Category;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Circular;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Comparison;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Essay;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.GuestAuthor;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Guide;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.LabelledArticle;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Newsroom.Dispatch;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Section;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.SlugIntegrationTest;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Slugged;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Story;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.Valued;
import com.mewebstudio.springboot.jpa.slug.IntegrationTestSupport.VersionedArticle;
import com.mewebstudio.springboot.jpa.slug.SlugAnnotationIT.TenantKey;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.persistence.EntityManagerFactory;

import java.util.ArrayList;
import java.util.Collections;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.Serializable;
import java.util.Map;
import java.util.stream.Collectors;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.test.context.TestConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves that slugs follow the entities that they are built from, in the presence of manual slugs and of other
 * transactions. The connection pool is smaller than the number of concurrent transactions, so a refresh that needs a
 * second connection would fail.
 */
@SpringBootTest(
    classes = CascadeTestApplication.class,
    properties = {"spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari.connection-timeout=5000"}
)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SlugCascadeIT extends SlugIntegrationTest {
    /**
     * Changes the slug of an article by hand.
     */
    private static final String ASSIGN_SLUG = "update articles set slug = ? where id = ?";

    /**
     * Changes the slug of a versioned article by hand, like Hibernate would.
     */
    private static final String ASSIGN_VERSIONED_SLUG =
        "update versioned_articles set slug = ?, version = version + 1 where id = ?";

    /**
     * Changes something else in a versioned article, like Hibernate would.
     */
    private static final String ASSIGN_VERSIONED_NOTE =
        "update versioned_articles set note = ?, version = version + 1 where id = ?";

    /**
     * Allows articles without a slug, which the mapping does not.
     */
    private static final String ALLOW_MISSING_SLUGS =
        "alter table articles alter column slug drop not null;"
            + "alter table versioned_articles alter column slug drop not null";

    /**
     * Restores what the mapping says.
     */
    private static final String REQUIRE_SLUGS =
        "alter table articles alter column slug set not null;"
            + "alter table versioned_articles alter column slug set not null";

    /**
     * Removes the slug of a versioned article.
     */
    private static final String CLEAR_VERSIONED_SLUG = "update versioned_articles set slug = null where id = ?";

    /**
     * Deletes an article.
     */
    private static final String DELETE_ARTICLE = "delete from articles where id = ?";

    /**
     * Locks an article until the end of the transaction.
     */
    private static final String LOCK_ARTICLE = "select id from articles where id = ? for update";

    /**
     * Keeps what the tests work with.
     *
     * @param entityManagerFactory The factory of the application under test.
     * @param jdbc                 Reads and changes rows without Hibernate.
     */
    SlugCascadeIT(EntityManagerFactory entityManagerFactory, JdbcTemplate jdbc) {
        super(entityManagerFactory, jdbc);
    }

    /**
     * Returns an address of a private network.
     *
     * @param host The last part of the address.
     * @return The address.
     */
    private static InetAddress address(int host) {
        try {
            return InetAddress.getByAddress(new byte[]{10, 0, 0, (byte) host});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Does something once, after the library has read the dependents, and before it locks any of them.
     *
     * @param action What to do at that point.
     * @param block  The code that causes the refresh.
     */
    private void whileReading(Runnable action, Runnable block) {
        AtomicBoolean pending = new AtomicBoolean(true);
        ISlugGenerator generator = SlugUtil.getGenerator();
        SlugUtil.setGenerator(input -> {
            if (pending.getAndSet(false)) {
                action.run();
            }
            return generator.generate(input);
        });
        try {
            block.run();
        } finally {
            SlugUtil.setGenerator(generator);
        }
    }

    /**
     * Does something whenever the library is about to compute the new slug of a dependent. The rows are locked then.
     *
     * @param action What to do at that point.
     * @param block  The code that causes the refresh.
     */
    private void whileGenerating(Runnable action, Runnable block) {
        ISluggableProvider provider = SlugRegistry.getSluggableProvider();
        SlugRegistry.setSluggableProvider((entity, slug, compositeConstraintFields) -> {
            action.run();
            return provider.generateSlug(entity, slug, compositeConstraintFields);
        });
        try {
            block.run();
        } finally {
            SlugRegistry.setSluggableProvider(provider);
        }
    }

    /**
     * Runs code while articles can be stored without a slug.
     *
     * @param block The code.
     */
    private void allowingMissingSlugs(Runnable block) {
        jdbc.execute(ALLOW_MISSING_SLUGS);
        try {
            block.run();
        } finally {
            // A slug that is still missing would keep the constraint from coming back
            jdbc.update("update articles set slug = id::text where slug is null");
            jdbc.update("update versioned_articles set slug = id::text where slug is null");
            jdbc.execute(REQUIRE_SLUGS);
        }
    }

    /**
     * Runs several blocks at the same time.
     *
     * @param blocks The blocks. Each gets a thread, and they start together.
     * @return For each of them the failure it ended with, or null.
     */
    private List<Throwable> concurrently(List<Runnable> blocks) {
        CyclicBarrier start = new CyclicBarrier(blocks.size());
        List<FutureTask<Object>> running = blocks.stream().map(block -> new FutureTask<>(() -> {
            start.await(10, TimeUnit.SECONDS);
            block.run();
            return null;
        })).toList();
        List<Thread> threads = running.stream().map(Thread::new).toList();
        threads.forEach(Thread::start);
        try {
            return running.stream().map(SlugCascadeIT::failureOf).toList();
        } finally {
            threads.forEach(Thread::interrupt);
        }
    }

    /**
     * Waits for a block.
     *
     * @param running The running block.
     * @return The failure it ended with, or null.
     */
    private static Throwable failureOf(Future<?> running) {
        try {
            running.get(60, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Waits for the other parties of a barrier.
     *
     * @param barrier The barrier.
     */
    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Gives the transactions of a test time to overlap.
     */
    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("refreshes dependents with several transaction managers in the context")
    void refreshesDependentsWithSeveralTransactionManagers() {
        Category category = persist(new Category("Tech"));
        Article news = persist(new Article(category, "News"));
        Article duplicate = persist(new Article(category, "News"));
        Article unrelated = persist(new Article(persist(new Category("Food")), "News"));
        assertThat(storedSlug(news)).isEqualTo("tech-news");

        rename(category, "Science");

        assertThat(Stream.of(news, duplicate).map(this::storedSlug))
            .containsExactlyInAnyOrder("science-news", "science-news-2");
        assertThat(storedSlug(unrelated)).isEqualTo("food-news");
    }

    @Test
    @DisplayName("rolls back together with the update that triggered it")
    void rollsBackTogetherWithTheTriggeringUpdate() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        transaction.executeWithoutResult(status -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.flush();
            status.setRollbackOnly();
        });

        assertThat(storedSlug(article)).isEqualTo("tech-news");
    }

    @Test
    @DisplayName("an error during the refresh reaches the caller and undoes the update")
    void errorDuringRefreshReachesTheCallerAndUndoesTheUpdate() {
        Category category = persist(new Category("Tech"));
        persist(new Article(category, "News"));
        withoutArticles(() -> assertThatThrownBy(() -> rename(category, "Science"))
            .hasStackTraceContaining("relation \"articles\" does not exist"));

        assertThat(stored(Category.class, category.getId()).getName()).isEqualTo("Tech");
    }

    @Test
    @DisplayName("an update outside the slug source does not query for dependents")
    void updateOutsideTheSlugSourceDoesNotQueryForDependents() {
        Category category = persist(new Category("Tech"));
        persist(new Article(category, "News"));
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            update(Category.class, category.getId(), it -> it.setDescription("changed"));
            // Only LabelledArticle: Hibernate cannot tell whether its computed source property changed.
            assertThat(statistics.getQueryExecutionCount()).isEqualTo(1);

            statistics.clear();
            rename(category, "Science");
            assertThat(statistics.getQueryExecutionCount()).isGreaterThan(1);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    @DisplayName("refreshes a slug whose column is not named after its property")
    void refreshesASlugWhoseColumnIsNotNamedAfterItsProperty() {
        Category category = persist(new Category("Tech"));
        List<Guide> guides = Stream.of("en", "tr").map(it -> persist(new Guide(it, category, "News"))).toList();

        rename(category, "Science");

        assertThat(guides.stream().map(this::storedSlug)).containsExactly("science-news", "science-news");
    }

    @Test
    @DisplayName("refreshes dependents whose name in queries is not the one of their class")
    void refreshesDependentsWithAnotherNameInQueries() {
        Category category = persist(new Category("Tech"));
        Dispatch nested = persist(new Dispatch(category, "News"));
        Circular renamed = persist(new Circular(category, "News"));

        rename(category, "Science");

        assertThat(List.of(stored(Dispatch.class, nested.getId()).getSlug(),
            stored(Circular.class, renamed.getId()).getSlug())).containsExactly("science-news", "science-news");
    }

    @Test
    @DisplayName("respects a composite unique constraint")
    void respectsACompositeUniqueConstraint() {
        Category category = persist(new Category("Tech"));
        List<ArticleTranslation> translations = Stream.of("en", "tr")
            .map(locale -> persist(new ArticleTranslation(locale, category, "News")))
            .toList();

        rename(category, "Science");

        assertThat(translations.stream().map(this::storedSlug)).containsExactly("science-news", "science-news");
    }

    @Test
    @DisplayName("keeps manual slugs")
    void keepsManualSlugs() {
        Category category = persist(new Category("Tech"));
        Article manual = persist(withSlug(new Article(category, "News"), "my-slug"));
        Article generated = persist(new Article(category, "News"));

        inTransaction(() -> {
            Category managed = entityManager.find(Category.class, category.getId());
            managed.setName("Biology");
            entityManager.flush();
            managed.setName("Science");
        });

        assertThat(storedSlug(manual)).isEqualTo("my-slug");
        assertThat(storedSlug(generated)).isEqualTo("science-news");
    }

    @Test
    @DisplayName("keeps manual slugs built from a computed property")
    void keepsManualSlugsBuiltFromAComputedProperty() {
        Category category = persist(new Category("Tech"));
        LabelledArticle manual = persist(withSlug(new LabelledArticle(category, "News"), "my-slug"));
        LabelledArticle generated = persist(new LabelledArticle(category, "News"));
        assertThat(storedSlug(generated)).isEqualTo("tech-label-news");

        rename(category, "Science");

        assertThat(storedSlug(manual)).isEqualTo("my-slug");
        assertThat(storedSlug(generated)).isEqualTo("science-label-news");
    }

    @Test
    @DisplayName("keeps a slug that another transaction changed after it was read")
    void keepsASlugThatAnotherTransactionChanged() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        whileReading(() -> elsewhere(() -> jdbc.update(ASSIGN_SLUG, "my-slug", article.getId())),
            () -> rename(category, "Science"));

        assertThat(storedSlug(article)).isEqualTo("my-slug");
    }

    @Test
    @DisplayName("keeps a slug that another transaction assigned after it was read, even if it looks generated")
    void keepsAnAssignedSlugEvenIfItLooksGenerated() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        whileReading(() -> elsewhere(() -> update(Article.class, article.getId(), it -> it.setSlug("tech-news-2"))),
            () -> rename(category, "Science"));

        assertThat(storedSlug(article)).isEqualTo("tech-news-2");
    }

    @Test
    @DisplayName("follows a slug that another transaction generated from a new title after it was read")
    void followsASlugThatAnotherTransactionGeneratedFromANewTitle() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        whileReading(() -> elsewhere(() -> update(Article.class, article.getId(), it -> it.setTitle("News 2"))),
            () -> rename(category, "Science"));

        assertThat(storedSlug(article)).isEqualTo("science-news-2");
    }

    @Test
    @DisplayName("follows a missing slug that another transaction generated after it was read")
    void followsAMissingSlugThatAnotherTransactionGenerated() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        allowingMissingSlugs(() -> {
            jdbc.update(ASSIGN_SLUG, null, article.getId());

            inTransaction(() -> {
                entityManager.find(Article.class, article.getId());
                elsewhere(() -> update(Article.class, article.getId(), it -> it.setNote("changed")));
                entityManager.find(Category.class, category.getId()).setName("Science");
            });

            assertThat(storedSlug(article)).isEqualTo("science-news");
        });
    }

    @Test
    @DisplayName("refreshes an entity that another transaction changed elsewhere after it was read")
    void refreshesAnEntityThatWasChangedElsewhereAfterItWasRead() {
        Category category = persist(new Category("Tech"));
        VersionedArticle article = persist(new VersionedArticle(category, "News"));

        whileReading(() -> elsewhere(() -> jdbc.update(ASSIGN_VERSIONED_NOTE, "theirs", article.getId())),
            () -> rename(category, "Science"));

        VersionedArticle stored = stored(VersionedArticle.class, article.getId());
        assertThat(List.of(stored.getSlug(), stored.getNote())).containsExactly("science-news", "theirs");
    }

    @Test
    @DisplayName("gives a dependent without a slug one, versioned or not")
    void fillsAMissingSlugOfADependent() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));
        VersionedArticle versioned = persist(new VersionedArticle(category, "News"));
        allowingMissingSlugs(() -> {
            jdbc.update(ASSIGN_SLUG, null, article.getId());
            jdbc.update(CLEAR_VERSIONED_SLUG, versioned.getId());

            rename(category, "Science");

            assertThat(List.of(storedSlug(article), storedSlug(versioned)))
                .containsExactly("science-news", "science-news");
            assertThat(stored(VersionedArticle.class, versioned.getId()).getVersion())
                .isEqualTo(versioned.getVersion() + 1);
        });
    }

    @Test
    @DisplayName("reads only the dependents of the updated entity")
    void readsOnlyTheDependentsOfTheUpdatedEntity() {
        Category category = persist(new Category("Tech"));
        persist(new Article(category, "News"));
        persist(new Article(persist(new Category("Food")), "News"));

        int loaded = inTransaction(() -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.flush();
            return entityManager.unwrap(Session.class).getStatistics().getEntityCount();
        });

        assertThat(loaded).describedAs("the category and its article").isEqualTo(2);
    }

    @Test
    @DisplayName("fails instead of overwriting a missing slug that was assigned under the lock")
    void failsInsteadOfOverwritingAMissingSlugThatWasAssignedUnderTheLock() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        allowingMissingSlugs(() -> {
            jdbc.update(ASSIGN_SLUG, null, article.getId());

            assertThatThrownBy(() -> whileGenerating(
                () -> jdbc.update(ASSIGN_SLUG, "my-slug", article.getId()),
                () -> rename(category, "Science"))).isInstanceOf(ConcurrencyFailureException.class);
        });
    }

    @Test
    @DisplayName("fails if the version of a dependent changed under the lock")
    void failsIfTheVersionOfADependentChangedUnderTheLock() {
        Category category = persist(new Category("Tech"));
        VersionedArticle article = persist(new VersionedArticle(category, "News"));

        assertThatThrownBy(() -> whileGenerating(
            () -> jdbc.update(ASSIGN_VERSIONED_NOTE, "theirs", article.getId()),
            () -> rename(category, "Science"))).isInstanceOf(ConcurrencyFailureException.class);

        assertThat(storedSlug(article)).isEqualTo("tech-news");
    }

    @Test
    @DisplayName("refreshes only the right row, whatever the identifier looks like")
    void refreshesOnlyTheRightRow() {
        Category category = persist(new Category("Tech"));
        List<String> titles = List.of("News", "Sport");
        List<LinkedArticle> dependents = IntStream.range(0, titles.size()).boxed()
            .flatMap(index -> Stream.<LinkedArticle>of(
                new LoanedArticle(new ShelfMark(index), category, titles.get(index)),
                new ShelvedArticle(index, category, titles.get(index)),
                new TenantArticle("tenant-" + index, category, titles.get(index)),
                new KeyedArticle("key-" + index, category, titles.get(index))))
            .map(this::persist)
            .toList();

        rename(category, "Science");

        Map<Class<?>, List<String>> slugs = dependents.stream().collect(Collectors.groupingBy(Object::getClass,
            Collectors.mapping(this::storedSlug, Collectors.toList())));
        assertThat(slugs).hasSize(4).allSatisfy((type, found) ->
            assertThat(found).containsExactly("science-news", "science-sport"));
    }

    @Test
    @DisplayName("fails if a dependent is deleted after it was read, and succeeds on retry")
    void failsIfADependentIsDeletedAndSucceedsOnRetry() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        assertThatThrownBy(() -> whileReading(
            () -> elsewhere(() -> jdbc.update(DELETE_ARTICLE, article.getId())),
            () -> rename(category, "Science"))).isInstanceOf(ConcurrencyFailureException.class);

        rename(category, "Science");
    }

    @Test
    @DisplayName("fails instead of overwriting a slug that changed under the lock")
    void failsInsteadOfOverwritingASlugThatChangedUnderTheLock() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        assertThatThrownBy(() -> whileGenerating(
            () -> jdbc.update(ASSIGN_SLUG, "my-slug", article.getId()),
            () -> rename(category, "Science"))).isInstanceOf(ConcurrencyFailureException.class);

        assertThat(storedSlug(article)).isEqualTo("tech-news");
    }

    @Test
    @DisplayName("an unrelated edit after a skipped refresh does not write the stale slug back")
    void unrelatedEditAfterASkippedRefreshKeepsTheOtherSlug() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            Article managed = entityManager.find(Article.class, article.getId());
            elsewhere(() -> jdbc.update(ASSIGN_SLUG, "my-slug", article.getId()));
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.flush();
            assertThat(managed.getSlug()).isEqualTo("my-slug");
            managed.setNote("edited");
        });

        Article stored = stored(Article.class, article.getId());
        assertThat(List.of(stored.getSlug(), stored.getNote())).containsExactly("my-slug", "edited");
    }

    @Test
    @DisplayName("an unrelated edit after a skipped refresh does not write the stale slug back to a versioned entity")
    void unrelatedEditAfterASkippedRefreshKeepsTheOtherSlugOfAVersionedEntity() {
        Category category = persist(new Category("Tech"));
        VersionedArticle article = persist(new VersionedArticle(category, "News"));

        inTransaction(() -> {
            VersionedArticle managed = entityManager.find(VersionedArticle.class, article.getId());
            elsewhere(() -> jdbc.update(ASSIGN_VERSIONED_SLUG, "my-slug", article.getId()));
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.flush();
            assertThat(managed.getSlug()).isEqualTo("my-slug");
            managed.setNote("edited");
        });

        VersionedArticle stored = stored(VersionedArticle.class, article.getId());
        assertThat(List.of(stored.getSlug(), stored.getNote())).containsExactly("my-slug", "edited");
    }

    @Test
    @DisplayName("keeps a slug assigned in the same flush even if it looks generated")
    void keepsASlugAssignedInTheSameFlush() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            Article managed = entityManager.find(Article.class, article.getId());
            managed.setTitle("Briefs");
            managed.setSlug("tech-briefs");
        });

        assertThat(storedSlug(article)).isEqualTo("tech-briefs");
    }

    @Test
    @DisplayName("tells assigned from generated slugs of dependents that are new in the same flush")
    void tellsAssignedFromGeneratedSlugsOfNewDependents() {
        Category category = persist(new Category("Tech"));

        List<Article> articles = inTransaction(() -> {
            Category managed = entityManager.find(Category.class, category.getId());
            List<Article> created = List.of(
                withSlug(new Article(managed, "Briefs"), "tech-briefs"), new Article(managed, "News"));
            created.forEach(entityManager::persist);
            managed.setName("Science");
            return created;
        });

        assertThat(storedSlug(articles.get(0))).isEqualTo("tech-briefs");
        assertThat(storedSlug(articles.get(1))).isEqualTo("science-news");
    }

    @Test
    @DisplayName("follows a slug that is regenerated in the same flush as the dependent")
    void followsASlugThatIsRegeneratedInTheSameFlush() {
        Section section = persist(new Section("Tech"));
        Story story = persist(new Story(section, "News"));
        assertThat(storedSlug(story)).isEqualTo("tech-news");

        inTransaction(() -> {
            // Loaded first, so Hibernate asks for its slug while the section still has the old one
            entityManager.find(Story.class, story.getId()).setTitle("Briefs");
            entityManager.find(Section.class, section.getId()).setTitle("Science");
        });

        assertThat(storedSlug(story)).isEqualTo("science-briefs");
    }

    @Test
    @DisplayName("follows a slug that is regenerated after a query that did not need a flush")
    void followsASlugThatIsRegeneratedAfterAQuery() {
        Section section = persist(new Section("Tech"));
        Story story = persist(new Story(section, "News"));

        inTransaction(() -> {
            entityManager.find(Story.class, story.getId()).setTitle("Briefs");
            entityManager.createQuery("select count(p) from Post p").getSingleResult();
            entityManager.find(Section.class, section.getId()).setTitle("Science");
        });

        assertThat(storedSlug(story)).isEqualTo("science-briefs");
    }

    @Test
    @DisplayName("refreshes dependents that are lazy proxies and have no getter for the source")
    void refreshesDependentsThatAreLazyProxies() {
        Author author = persist(new Author("Jane"));
        Essay essay = persist(new Essay(author, "Notes"));

        inTransaction(() -> {
            Essay reference = entityManager.getReference(Essay.class, essay.getId());
            entityManager.find(Author.class, author.getId()).rename("Joan");
            entityManager.flush();
            assertThat(reference.getSlug()).isEqualTo("joan-notes");
        });

        assertThat(storedSlug(essay)).isEqualTo("joan-notes");
    }

    @Test
    @DisplayName("follows a related entity of a subclass")
    void followsARelatedEntityOfASubclass() {
        Author author = persist(new GuestAuthor("Jane"));
        Essay essay = persist(new Essay(author, "Notes"));

        inTransaction(() -> entityManager.find(Author.class, author.getId()).rename("Joan"));

        assertThat(storedSlug(essay)).isEqualTo("joan-notes");
    }

    @RepeatedTest(20)
    @DisplayName("crossed associations do not deadlock and follow both changes")
    void crossedAssociationsDoNotDeadlock() {
        Category tech = persist(new Category("Tech"));
        Category food = persist(new Category("Food"));
        List<Comparison> comparisons =
            Stream.of(new Comparison(tech, food), new Comparison(food, tech)).map(this::persist).toList();

        // The pause lets each transaction write one row before it asks for the next
        whileGenerating(SlugCascadeIT::pause, () -> assertThat(
            concurrently(List.of(() -> rename(tech, "Science"), () -> rename(food, "Travel"))))
            .allMatch(Objects::isNull));

        assertThat(comparisons.stream().map(this::storedSlug)).containsExactly("science-travel", "travel-science");
    }

    /**
     * The slugs get their suffixes in the order in which the rows are locked. Hibernate sorts the parts by name.
     */
    @Test
    @DisplayName("locks rows in the order of the parts of a composite identifier, whatever its text is")
    void locksRowsInTheOrderOfTheIdentifierParts() {
        List<SignatureKey> keys = IntStream.range(0, 12)
            .mapToObj(i -> new SignatureKey(i / 6, new byte[]{(byte) (i / 3 % 2)}, address(i % 3)))
            .toList();
        Category category = persist(new Category("Tech"));
        for (int i = keys.size() - 1; i >= 0; i--) {
            persist(new SignedArticle(keys.get(i), category));
        }

        rename(category, "Science");

        assertThat(keys.stream().map(key -> stored(SignedArticle.class, key).getSlug())).containsExactlyElementsOf(
            Stream.concat(Stream.of("science-news"), IntStream.range(2, 13).mapToObj(i -> "science-news-" + i))
                .toList());
    }

    @Test
    @DisplayName("a deadlock with locks of the application is reported as retryable")
    void aDeadlockWithLocksOfTheApplicationIsRetryable() {
        List<Category> categories = IntStream.range(0, 2).mapToObj(i -> persist(new Category("Tech " + i))).toList();
        List<Article> articles = categories.stream().map(it -> persist(new Article(it, "News"))).toList();
        CyclicBarrier locked = new CyclicBarrier(2);

        // Each transaction holds the row that the refresh of the other one needs
        List<Throwable> failures = concurrently(IntStream.range(0, 2).<Runnable>mapToObj(index -> () ->
            inTransaction(() -> {
                jdbc.queryForMap(LOCK_ARTICLE, articles.get(1 - index).getId());
                await(locked);
                entityManager.find(Category.class, categories.get(index).getId()).setName("Science " + index);
            })).toList());

        assertThat(failures.stream().filter(Objects::nonNull))
            .singleElement().isInstanceOf(ConcurrencyFailureException.class);
        IntStream.range(0, 2).forEach(i -> rename(categories.get(i), "Science " + i));
        assertThat(articles.stream().map(this::storedSlug)).containsExactly("science-0-news", "science-1-news");
    }

    @Test
    @DisplayName("increments the version of a refreshed entity")
    void incrementsTheVersionOfARefreshedEntity() {
        Category category = persist(new Category("Tech"));
        VersionedArticle article = persist(new VersionedArticle(category, "News"));

        rename(category, "Science");

        VersionedArticle stored = stored(VersionedArticle.class, article.getId());
        assertThat(stored.getSlug()).isEqualTo("science-news");
        assertThat(stored.getVersion()).isEqualTo(article.getVersion() + 1);
    }

    @Test
    @DisplayName("keeps entities that are already loaded in step with the refreshed row")
    void keepsLoadedEntitiesInStepWithTheRefreshedRow() {
        Category category = persist(new Category("Tech"));
        VersionedArticle article = persist(new VersionedArticle(category, "News"));

        inTransaction(() -> {
            VersionedArticle managed = entityManager.find(VersionedArticle.class, article.getId());
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.flush();
            assertThat(managed.getSlug()).isEqualTo("science-news");
            managed.setNote("changed after the refresh");
        });

        assertThat(storedSlug(article)).isEqualTo("science-news");
    }

    @Test
    @DisplayName("follows both when a related entity and its dependent change in one flush")
    void followsBothWhenRelatedEntityAndDependentChangeInOneFlush() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.find(Article.class, article.getId()).setTitle("Briefs");
        });

        assertThat(storedSlug(article)).isEqualTo("science-briefs");
    }

    @Test
    @DisplayName("follows both when a query flushes between the two changes")
    void followsBothWhenAQueryFlushesBetweenTheChanges() {
        Category category = persist(new Category("Tech"));
        Article article = persist(new Article(category, "News"));

        inTransaction(() -> {
            entityManager.find(Category.class, category.getId()).setName("Science");
            entityManager.createQuery("select count(c) from Category c").getSingleResult();
            entityManager.find(Article.class, article.getId()).setTitle("Briefs");
        });

        assertThat(storedSlug(article)).isEqualTo("science-briefs");
    }

    @Test
    @DisplayName("follows two related entities that change in one flush")
    void followsTwoRelatedEntitiesThatChangeInOneFlush() {
        Category tech = persist(new Category("Tech"));
        Category food = persist(new Category("Food"));
        Comparison comparison = persist(new Comparison(tech, food));
        assertThat(storedSlug(comparison)).isEqualTo("tech-food");

        inTransaction(() -> {
            entityManager.find(Category.class, tech.getId()).setName("Science");
            entityManager.find(Category.class, food.getId()).setName("Travel");
        });

        assertThat(storedSlug(comparison)).isEqualTo("science-travel");
    }

    @RepeatedTest(20)
    @DisplayName("needs no more connections than the transactions that trigger it")
    void needsNoMoreConnectionsThanTheTriggeringTransactions() {
        List<Category> categories = IntStream.range(0, 8).mapToObj(i -> persist(new Category("Tech " + i))).toList();
        List<Article> articles = categories.stream().map(it -> persist(new Article(it, "News"))).toList();

        assertThat(concurrently(IntStream.range(0, 8)
            .<Runnable>mapToObj(i -> () -> rename(categories.get(i), "Science " + i))
            .toList())).allMatch(Objects::isNull);

        assertThat(articles.stream().map(this::storedSlug))
            .containsExactlyElementsOf(IntStream.range(0, 8).mapToObj(i -> "science-" + i + "-news").toList());
    }

    /**
     * What the entities have in common that differ in their identifiers.
     */
    @MappedSuperclass
    public abstract static class LinkedArticle implements Slugged {
        /**
         * The slug.
         */
        @Slug
        @Column(unique = true, nullable = false)
        private String permalink;

        /**
         * For Hibernate and the entities.
         */
        protected LinkedArticle() {
        }

        /**
         * Reads the slug.
         *
         * @return The slug.
         */
        @Override
        public String getSlug() {
            return permalink;
        }

        /**
         * Changes the slug.
         *
         * @param slug The new value.
         */
        @Override
        public void setSlug(String slug) {
            this.permalink = slug;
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
         * Creates an identifier.
         *
         * @param number The second part. The first one is always the same.
         */
        ShelfMark(int number) {
            this.room = "A";
            this.number = number;
        }

        /**
         * Compares both parts.
         *
         * @param other The object to compare with.
         * @return True if it is an identifier with the same parts.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof ShelfMark mark && number == mark.number && Objects.equals(room, mark.room);
        }

        /**
         * Combines both parts.
         *
         * @return The hash code.
         */
        @Override
        public int hashCode() {
            return Objects.hash(room, number);
        }
    }

    /**
     * Built from a related entity. The composite identifier is one property.
     */
    @Entity
    @Table(name = "loaned_articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class LoanedArticle extends LinkedArticle implements Valued {
        /**
         * The identifier, assigned by the application.
         */
        @EmbeddedId
        private ShelfMark shelfMark;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected LoanedArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param shelfMark The identifier.
         * @param category  The related entity that the slug is built from.
         * @param title     The second part of the slug.
         */
        LoanedArticle(ShelfMark shelfMark, Category category, String title) {
            this.shelfMark = shelfMark;
            this.category = category;
            this.title = title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(shelfMark, category, title);
        }
    }

    /**
     * Built from a related entity. The composite identifier is spread over the properties of the entity.
     */
    @Entity
    @Table(name = "shelved_articles")
    @IdClass(ShelfMark.class)
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class ShelvedArticle extends LinkedArticle implements Valued {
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
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected ShelvedArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param number   The second part of the identifier.
         * @param category The related entity that the slug is built from.
         * @param title    The second part of the slug.
         */
        ShelvedArticle(int number, Category category, String title) {
            this.room = "A";
            this.number = number;
            this.category = category;
            this.title = title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(room, number, category, title);
        }
    }

    /**
     * Built from a related entity that Hibernate loads together with it. One part of the composite identifier is called
     * "id".
     */
    @Entity
    @Table(name = "tenant_articles")
    @IdClass(TenantKey.class)
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class TenantArticle extends LinkedArticle implements Valued {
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
         * The related entity that the slug is built from.
         */
        @ManyToOne
        private Category category;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected TenantArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param tenant   The first part of the identifier. The second part is the same for all tenants.
         * @param category The related entity that the slug is built from.
         * @param title    The second part of the slug.
         */
        TenantArticle(String tenant, Category category, String title) {
            this.tenant = tenant;
            this.id = 1;
            this.category = category;
            this.title = title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(tenant, id, category, title);
        }
    }

    /**
     * A composite identifier that cannot be told from another one by its text, and that is not comparable.
     */
    @Embeddable
    public static class SignatureKey implements Serializable {
        /**
         * The first part.
         */
        private int number;

        /**
         * The second part.
         */
        private byte[] signature;

        /**
         * The third part. Hibernate has no order for addresses.
         */
        private InetAddress terminal;

        /**
         * For Hibernate.
         */
        protected SignatureKey() {
        }

        /**
         * Creates an identifier.
         *
         * @param number    The first part.
         * @param signature The second part.
         * @param terminal  The third part.
         */
        SignatureKey(int number, byte[] signature, InetAddress terminal) {
            this.number = number;
            this.signature = signature;
            this.terminal = terminal;
        }

        /**
         * Compares the parts.
         *
         * @param other The object to compare with.
         * @return True if all of them are the same.
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof SignatureKey key && number == key.number
                && Arrays.equals(signature, key.signature) && Objects.equals(terminal, key.terminal);
        }

        /**
         * Combines the parts.
         *
         * @return A number that is the same for equal keys.
         */
        @Override
        public int hashCode() {
            return Objects.hash(number, Arrays.hashCode(signature), terminal);
        }

        /**
         * Says nothing about the parts.
         *
         * @return The same text for all keys.
         */
        @Override
        public String toString() {
            return "SignatureKey";
        }
    }

    /**
     * Built from a related entity, with a {@link SignatureKey}.
     */
    @Entity
    @Table(name = "signed_articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class SignedArticle extends LinkedArticle implements Valued {
        /**
         * The identifier, assigned by the application.
         */
        @EmbeddedId
        private SignatureKey key;

        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected SignedArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param key      The identifier.
         * @param category The related entity that the slug is built from.
         */
        SignedArticle(SignatureKey key, Category category) {
            this.key = key;
            this.category = category;
            this.title = "News";
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Arrays.asList(key, category, title);
        }
    }

    /**
     * Leaves the types of the identifier and of the version to its entities.
     *
     * @param <K> The type of the identifier.
     * @param <V> The type of the version.
     */
    @MappedSuperclass
    public abstract static class Keyed<K, V> extends LinkedArticle implements Valued {
        /**
         * The identifier, assigned by the application.
         */
        @Id
        @Column(name = "article_key")
        private K key;

        /**
         * Incremented by every update.
         */
        @Version
        private V version;

        /**
         * For Hibernate.
         */
        protected Keyed() {
        }

        /**
         * Assigns the identifier.
         *
         * @param key The identifier.
         */
        protected Keyed(K key) {
            this.key = key;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            return Collections.singletonList(key);
        }
    }

    /**
     * Built from a related entity. The inherited identifier and version have type parameters.
     */
    @Entity
    @Table(name = "keyed_articles")
    @EntityListeners(SlugListener.class)
    @SlugSource(fields = {"category.name", "title"})
    public static class KeyedArticle extends Keyed<String, Integer> {
        /**
         * The related entity that the slug is built from.
         */
        @ManyToOne(fetch = FetchType.LAZY)
        private Category category;

        /**
         * The second part of the slug.
         */
        private String title;

        /**
         * For Hibernate.
         */
        protected KeyedArticle() {
        }

        /**
         * Creates a new entity.
         *
         * @param key      The identifier.
         * @param category The related entity that the slug is built from.
         * @param title    The second part of the slug.
         */
        KeyedArticle(String key, Category category, String title) {
            super(key);
            this.category = category;
            this.title = title;
        }

        /**
         * Lists what the application has given this entity.
         *
         * @return The values.
         */
        @Override
        public List<Object> values() {
            List<Object> values = new ArrayList<>(super.values());
            values.addAll(Arrays.asList(category, title));
            return values;
        }
    }
}
