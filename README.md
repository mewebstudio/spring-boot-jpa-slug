# Slug Generator for Spring Boot

[![License](https://img.shields.io/badge/License-MIT-blue.svg)](https://opensource.org/licenses/MIT)
[![Maven Central](https://img.shields.io/maven-central/v/com.mewebstudio/spring-boot-jpa-slug)](https://central.sonatype.com/artifact/com.mewebstudio/spring-boot-jpa-slug)
[![Javadoc](https://javadoc.io/badge2/com.mewebstudio/spring-boot-jpa-slug/javadoc.svg)](https://javadoc.io/doc/com.mewebstudio/spring-boot-jpa-slug)

A simple and customizable slug generation solution for Spring Boot applications, designed to easily create and manage
slugs for entities. This package integrates with JPA entities and provides a flexible way to generate unique slugs for
your models.

---

## 📑 Table of Contents

- [✅ Features](#-features)
- [📥 Installation](#-installation)
- [🚀 Usage](#-usage)
    - [1. Add the
      `@EnableSlug` annotation to your Spring Boot application class:](#1-add-the-enableslug-annotation-to-your-spring-boot-application-class)
    - [2. Implement a Custom Slug Generator (Optional)](#2-implement-a-custom-slug-generator-optional)
    - [3. Add a Slug to Your Entity](#3-add-a-slug-to-your-entity)
    - [4. Using Composite Unique Constraints (Optional)](#4-using-composite-unique-constraints-optional)
    - [5. Handling Slug Generation](#5-handling-slug-generation)
    - [6. Cascade Updates (Optional)](#6-cascade-updates-optional)
- [📘 API Overview](#-api-overview)
    - [`ISluggable`](#isluggable)
    - [`@SlugSource`](#slugsource)
    - [`@Slug`](#slug)
    - [`EnableSlug`](#enableslug)
    - [`ISlugGenerator`](#isluggenerator)
    - [`SlugUtil`](#slugutil)
    - [`SlugRegistry`](#slugregistry)
    - [`ISluggableProvider`](#isluggableprovider)
    - [`SlugListener`](#sluglistener)
    - [`SlugAutoConfiguration`](#slugautoconfiguration)
    - [`SlugMappingIntegrator`](#slugmappingintegrator)
    - [`SlugCascadeListener`](#slugcascadelistener)
    - [`SlugOperationException`](#slugoperationexception)
- [🛠 Requirements](#-requirements)
    - [Limitations](#limitations)
- [📝 Changes in 0.1.9](#-changes-in-019)
- [⏳ Deprecated in 0.1.9, removed in 1.0.0](#-deprecated-in-019-removed-in-100)
- [🔁 Other Implementations](#-other-implementations)
- [🤝 Contributing](#-contributing)
- [📄 License](#-license)
- [💡 Example Implementations](#-example-implementations)

## ✅ Features

- **Customizable Slug Generation**: Provides an interface for defining custom slug generation logic using
  `ISlugGenerator`.
- **Automatic Slug Assignment**: Automatically generates and assigns slugs to entities upon creation or update, and
  keeps the slugs you assign yourself.
- **Unique Slugs**: Looks for a slug that is still free, adding suffixes if needed.
  A [unique constraint in the database](#uniqueness-needs-a-database-constraint) makes it certain.
- **Multi-Field Slug Sources**: Combine multiple fields into a single slug using
  `@SlugSource(fields = {"title", "description"})` at class level.
- **Dot-Notation for Related Entities**: Reference fields from related entities with dot-notation:
  `@SlugSource(fields = {"category.name", "title"})`.
- **Any Property Name**: An entity implements the marker interface `ISluggable` and marks the property that holds the
  slug with [`@Slug`](#the-property-for-the-slug).
- **Start-up Checks**: An application whose slugs would never be generated, for example without the listener, does not
  start.
- **Cascade Slug Updates** (opt-in): When a related entity (e.g. `Category`) is updated, slugs of dependent entities
  (e.g. `Article`) are refreshed — no `@EntityListeners` needed on the related entity.
- **Composite Unique Constraint Support**: Automatically detects and respects composite unique constraints (e.g.,
  `locale + slug`) for multi-locale entities.
- **Integration with Spring Boot**: Easily integrates with Spring Boot using `@EnableSlug` and `SlugRegistry`.

## 📥 Installation

The library does not bring a Spring Boot version of its own. Your application has to declare
`spring-boot-starter-data-jpa` itself, in one of the [supported versions](#-requirements).

#### for Maven users

Add the following dependency to your `pom.xml`:

```xml
<dependency>
    <groupId>com.mewebstudio</groupId>
    <artifactId>spring-boot-jpa-slug</artifactId>
    <version>0.1.9</version>
</dependency>
```

#### for Gradle users

```groovy
implementation 'com.mewebstudio:spring-boot-jpa-slug:0.1.9'
```

## 🚀 Usage

### 1. Add the `@EnableSlug` annotation to your Spring Boot application class:

```java
import com.mewebstudio.springboot.jpa.slug.EnableSlug;

@SpringBootApplication
@EnableSlug // Specify your custom generator if needed: @EnableSlug(generator = CustomSlugGenerator.class) 
public class SlugJavaImplApplication {
    public static void main(String[] args) {
        SpringApplication.run(SlugJavaImplApplication.class, args);
    }
}
```

### 2. Implement a Custom Slug Generator (Optional)

The default generator keeps `a-z`, `0-9`, spaces and hyphens and removes everything else. **It does not transliterate
non-ASCII letters, it drops them**: `Crème Brûlée` becomes `crme-brle`. If your texts are not plain English, register
your own generator.

A generator is a class with a no-argument constructor that implements `ISlugGenerator`. This one needs nothing but the
JDK and covers accented Latin letters:

```java
import com.mewebstudio.springboot.jpa.slug.ISlugGenerator;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;

public class LatinSlugGenerator implements ISlugGenerator {
    // Letters that Unicode does not split into a base letter and an accent. Add the ones your languages use.
    private static final Map<String, String> SPECIAL =
        Map.of("ı", "i", "ß", "ss", "æ", "ae", "ø", "o", "đ", "d", "ł", "l");

    @Override
    public String generate(String input) {
        if (input == null) return null;

        String text = input.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> letter : SPECIAL.entrySet()) {
            text = text.replace(letter.getKey(), letter.getValue());
        }
        return Normalizer.normalize(text, Normalizer.Form.NFD) // "é" becomes "e" and an accent
            .replaceAll("\\p{M}+", "")                         // removes the accents
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
    }
}
```

Register it on your application class:

```java
@SpringBootApplication
@EnableSlug(generator = LatinSlugGenerator.class)
public class SlugApplication {
}
```

`Crème Brûlée` now becomes `creme-brulee`. The generator is applied once per slug. It also decides which slugs count
as [generated](#5-handling-slug-generation), so it has to return the same result for the same input.

### 3. Add a Slug to Your Entity

An entity needs four things. Start-up fails if one of the first three is missing:

|                                        |                                                                                                                           |
|----------------------------------------|---------------------------------------------------------------------------------------------------------------------------|
| `ISluggable`                           | Says that the entity has a slug. It has no members. *Since 0.1.9.*                                                        |
| `@EntityListeners(SlugListener.class)` | Generates the slug when the entity is saved. A parent entity, a mapped superclass or an `orm.xml` can declare it as well. |
| `@Slug`                                | Marks the property that holds the slug. It can have any name. *Since 0.1.9.*                                              |
| `@SlugSource`                          | Says what the slug is built from. *Since 0.1.9.*                                                                          |

*Since 0.1.9.* The start-up check asks Hibernate which listeners it is going to call. These setups need attention:

- **Another listener calls `SlugListener`.** That works: create it with `new SlugListener(entityManagerFactory)`, where
  the argument is the `ObjectProvider<EntityManagerFactory>` that Spring passes to your listener, and call `handle` in
  `@PrePersist` and `@PreUpdate`. The library cannot see the call, so it logs a warning if an entity has listeners of
  your application for one of these events, but not `SlugListener`. Listeners of frameworks, such as
  `AuditingEntityListener`, cannot call it and do not count: listeners in the packages `org.springframework`,
  `org.hibernate`, `jakarta` and `javax` are ignored. Start-up fails if there are no others. Callback methods of the
  entity itself do not count either.
- **An `orm.xml` declares the listener.** Write the element without content,
  `<entity-listener class="com.mewebstudio.springboot.jpa.slug.SlugListener"/>`, and no `<pre-persist>` or
  `<pre-update>` in it. With either of them, Hibernate 6 (Spring Boot 3.5) ignores the annotations of the listener and
  can leave out inserts or updates, even if you write both. The library logs a warning then. Hibernate 7 (Spring Boot
  4.2) is not affected.
- **`hibernate.jpa_callbacks.enabled=false`.** Hibernate then calls no listener at all. Start-up fails; remove the
  setting.

Entities with the deprecated `ISlugSupport` or `@SlugField` are never rejected for a missing piece,
see [below](#-deprecated-in-019-removed-in-100).

#### Single source (annotation on the property)

```java
import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugSource;

@Entity
@EntityListeners(SlugListener.class)
public class Category implements ISluggable {
    @Id
    @GeneratedValue
    private Long id;

    @SlugSource
    private String name;

    @Slug
    @Column(unique = true, nullable = false)
    private String slug;

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }
}
// name="Home & Garden"
// → slug = "home-garden"
```

#### Multiple sources (annotation on the class)

Place `@SlugSource` on the class and list the properties to combine. Values are joined with a space (configurable via
`separator`) before slug generation.

```java
@Entity
@EntityListeners(SlugListener.class)
@SlugSource(fields = {"title", "description"})
public class Article implements ISluggable {
    @Id
    private Long id;

    private String title;
    private String description;

    @Slug
    @Column(unique = true, nullable = false)
    private String slug;

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }
}
// title="Hello World", description="A great article"
// → slug = "hello-world-a-great-article"
```

The values can be strings, characters, numbers, booleans, enums (their name is used), UUIDs and `java.time` values.
`null` and blank values are skipped. Any other type, such as an entity or a collection, is ignored with a warning in the
log.

Custom separator example:

```java
@SlugSource(fields = {"brand", "model"}, separator = " - ")
```

#### Dot-notation for related entities

Reference a property of a related entity using dot-notation. The library automatically navigates the object graph at
persist/update time.

```java
@Entity
@EntityListeners(SlugListener.class)
@SlugSource(fields = {"category.name", "title"})
public class Article implements ISluggable {
    @Id
    private Long id;

    @ManyToOne
    private Category category;

    private String title;

    @Slug
    @Column(unique = true, nullable = false)
    private String slug;

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }
}
// category.name="Tech", title="AI News"
// → slug = "tech-ai-news"
```

> By default, a slug follows a related entity only when the entity that has the slug is updated itself.
> See [Cascade Updates](#6-cascade-updates-optional) to change that.  
> Deep traversal is supported: `"a.b.c"` resolves `entity.a.b.c` via getter/field reflection.

#### The property for the slug

The column, the identifier and the unique constraints are taken from the mapping, so their names do not matter:

```java
import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugSource;

@Entity
@EntityListeners(SlugListener.class)
public class Page implements ISluggable {
    @Id
    private String code;

    @SlugSource
    private String title;

    @Slug
    @Column(name = "url_path", unique = true, nullable = false)
    private String permalink;

    public String getCode() {
        return code;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getPermalink() {
        return permalink;
    }

    public void setPermalink(String permalink) {
        this.permalink = permalink;
    }
}
// title="About Us"
// → permalink = "about-us"
```

Everything in this document that is said about the slug applies to the marked property.

- The property has to be a persistent `String` with a column of its own, not a `@Formula`. It cannot be the identifier,
  and it cannot be in an embedded object.
- Hibernate has to write the column. `insertable = false` together with `updatable = false` is rejected.
- With property access, mark the getter or the field: both work.
- The property can be declared in a parent entity or a mapped superclass. An entity can have only one, superclasses
  included.
- An abstract entity can leave the property and the listener to its subclasses.

If one of these rules is broken, the application does not start, and the message names the entity.

### 4. Using Composite Unique Constraints (Optional)

For multi-locale entities, you can define composite unique constraints on `(locale, slug)`. The slug generator will
automatically detect and respect these constraints:

```java
@Entity
@Table(uniqueConstraints = {
    @UniqueConstraint(columnNames = {"locale", "slug"})
})
@EntityListeners(SlugListener.class)
public class ProductTranslation implements ISluggable {
    @Id
    @GeneratedValue
    private Long id;

    private String locale;

    @SlugSource
    private String title;

    // The same slug can exist in different locales; uniqueness is enforced per locale
    @Slug
    @Column(nullable = false)
    private String slug;

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }
}
```

Each constraint is checked on its own: with `(locale, slug)` and `(tenant, slug)`, a slug has to be free in the locale
and free for the tenant. A constraint column that is mapped by an association instead of a plain field is left out of
the check (this is logged), so slugs may get a suffix they do not need. Hibernate's type of the other columns decides
which values are equal: the amounts 1.0 and 1.00 are.

Entity types that share a slug column share their slugs. This is the case for the subclasses of a single-table or joined
hierarchy. With a table per class, each entity has a column of its own, and so does the parent entity. Entities with a
common mapped superclass also have a column each. Their slugs are independent.

### 5. Handling Slug Generation

Slugs are generated when entities are created or updated, and they can be customized using the logic provided in an [
`ISluggableProvider`](#isluggableprovider). If a slug is taken, `-2`, `-3`, ... up to `-101` is appended. The check
covers the database and the entities that the current Spring transaction has not written yet. A slug that you assign to
an entity that is already stored counts from the next flush on. If you discard an insert or update with `clear()` or
`detach()`, its slug is free again. If the check itself fails, the error is thrown to the caller.

| Situation                                                              | Slug            |
|------------------------------------------------------------------------|-----------------|
| The slug is `null` or blank                                            | Generated       |
| The slug is set before the entity is persisted                         | Kept            |
| The slug is changed by the application in an update                    | Kept            |
| The source changes, and the slug was generated from the previous value | Generated again |
| The source changes, and the slug is anything else (assigned by hand)   | Kept            |
| The source does not change                                             | Kept            |

A slug counts as generated if the current generator returns it for the previous source value, with or without one of the
numeric suffixes `-2` to `-101`. Everything else counts as assigned by hand. That includes slugs whose origin the
library cannot tell:

- slugs from before you changed the generator
- slugs from an `ISluggableProvider` that changes the slug other than by a numeric suffix, for example with a prefix:
  they are not generated again when the source changes
- slugs of an entity whose related entity was renamed earlier without a [cascade update](#6-cascade-updates-optional)

Set the slug to `null` to have it generated again at any time.

#### Uniqueness needs a database constraint

**Declare a unique constraint on the slug, in the database.** The library first looks for a free slug and then writes
it. Two transactions can find the same slug free at the same time, and only the database can stop the second one.
Without the constraint, both rows are stored with the same slug.

With the constraint, the second transaction fails and is rolled back. Through a Spring Data repository, or when the
insert happens at commit, you get Spring's `DataIntegrityViolationException`. An `EntityManager` that inserts at once
throws Hibernate's `ConstraintViolationException`. The library does not retry. Do it around the transaction, never
inside it:

```java
@Service
public class ArticleCreator {
    private final ArticleService articles; // ArticleService.create is @Transactional

    public ArticleCreator(ArticleService articles) {
        this.articles = articles;
    }

    public Article create(String title) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return articles.create(title);
            } catch (DataIntegrityViolationException e) {
                // The other transaction has committed: the next attempt sees its slug and picks another one.
            }
        }
        return articles.create(title);
    }
}
```

#### Slugs that contain a database-generated value

A value that the database issues on insert, such as a reference number, is not known when the entity is persisted.
Insert a draft and assign the final slug in the same transaction:

```java
@Transactional
public Listing create(String title) {
    Listing listing = new Listing(title);
    listing.setSlug("draft-" + UUID.randomUUID());
    entityManager.persist(listing);
    entityManager.flush(); // the database has now issued referenceNumber
    listing.setSlug(SlugUtil.generate(title + " " + listing.getReferenceNumber()));
    return listing;
}
```

With `@SlugSource(fields = {"title", "referenceNumber"})` on the class, `listing.setSlug(null)` has the same effect.

A `@Formula` in the slug source is not known either until Hibernate has read the entity from the database. The slug does
not contain its value before you set the slug to `null` for a later update.

### 6. Cascade Updates (Optional)

With cascade updates, renaming a `Category` also refreshes the slugs of the `Article` entities that are built from its
name:

```java
@SpringBootApplication
@EnableSlug(cascade = true)
public class SlugApplication {
}
```

- The refresh runs in the transaction of the update and on its connection, right after Hibernate has flushed the update.
  Both are committed together. If the refresh fails, for example at a unique constraint, the update fails with it.
- It reads all dependent entities into the persistence context, locks the rows whose slug has to change until the
  transaction ends, and reads them again. Mind this for categories with very many articles.
- Slugs that were assigned by hand, in the same transaction or earlier, or whose origin is unknown, are kept. Their ids
  are logged at `INFO`.
- A slug that another transaction has assigned in the meantime is kept as well, even if it looks generated, and its id
  is logged at `WARN`. Refreshing an entity increments its `@Version`.
- Rows are always locked in the same order, by entity type and by the columns of the identifier, so concurrent refreshes
  wait for each other. If a dependent entity is deleted at the same moment, or the database reports a deadlock with
  locks of your own, the transaction fails with Spring's `ConcurrencyFailureException` and can be repeated.
- Only the first association of a path is watched. With `@SlugSource(fields = {"category.parent.name"})`, renaming the
  parent category refreshes nothing. A `@Formula` of the related entity is not followed either: Hibernate does not
  compute it again after an update.
- The update has to go through Hibernate in a Spring-managed transaction. Bulk JPQL and SQL updates are not seen. An
  `EntityManager` that you create yourself is not supported; this is logged at `WARN`.

## 📘 API Overview

### `ISluggable`

*Since 0.1.9.* Marks an entity with a slug. It has no members.

```java
public interface ISluggable {
}
```

### `@SlugSource`

*Since 0.1.9.* Says what a slug is built from.

```java
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface SlugSource {
    String[] fields() default {};   // on a class: the properties to combine

    String separator() default " "; // on a class: joins their values before slug generation
}
```

| Usage                                                  | Behavior                                        |
|--------------------------------------------------------|-------------------------------------------------|
| `@SlugSource` on a field                               | Uses that field's value as slug source          |
| `@SlugSource(fields = {"f1", "f2"})` on a class        | Joins `f1` and `f2` values with `separator`     |
| `@SlugSource(fields = {"rel.field", "f2"})` on a class | Resolves `rel.field` via object graph traversal |
| Both on the class and on a field                       | The class takes priority                        |

The annotation on a field is inherited by subclasses. The one on a class is not: repeat it on every entity class that
needs it.

### `@Slug`

*Since 0.1.9.* Marks [the property that holds the slug](#the-property-for-the-slug).

```java
@Target({ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Slug {
}
```

### `EnableSlug`

Annotation to enable slug generation in your Spring Boot application. You can specify a custom slug generator by
providing the `generator` attribute.

```java
public @interface EnableSlug {
    Class<? extends ISlugGenerator> generator() default DefaultSlugGenerator.class;

    boolean cascade() default false;
}
```

### `ISlugGenerator`

The interface for implementing [custom slug generators](#2-implement-a-custom-slug-generator-optional).
`DefaultSlugGenerator` does not transliterate non-ASCII letters.

```java
public interface ISlugGenerator {
    String generate(String input);
}
```

### `SlugUtil`

Utility class for managing the global slug generator and slug creation.

```java
public class SlugUtil {
    public static void setGenerator(ISlugGenerator generator);

    public static ISlugGenerator getGenerator();

    public static String generate(String input);
}
```

### `SlugRegistry`

A registry to manage the global `ISluggableProvider` instance and cascade slug dependency map.

```java
public class SlugRegistry {
    public static void setSluggableProvider(ISluggableProvider provider);

    public static ISluggableProvider getSluggableProvider();

    public static void registerCascadeDependent(Class<?> intermediateClass, CascadeDependency dependency);

    public static List<CascadeDependency> getCascadeDependents(Class<?> type);

    public static void clearCascadeDependents();
}
```

`CascadeDependency` describes one dependency: the association (`fieldName`) of the dependent entity (`entityName`).
`@EnableSlug(cascade = true)` registers them for you, and then refreshes slugs only if the property that they are built
from has changed. For a dependency that you register yourself, every update of the related entity counts.

### `ISluggableProvider`

*Since 0.1.9.* Turns the base slug of an entity into its final slug. The one that is set up by default appends numeric
suffixes. The base slug has already been normalized by the generator.

```java
public interface ISluggableProvider {
    String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields);

    default String generateSlug(ISluggable entity, String slug) {
        return generateSlug(entity, slug, Collections.emptyMap());
    }
}
```

`entity` is the entity itself. `compositeConstraintFields` has the values of the other columns in its unique
constraints; the default provider does not use it, because it reads each constraint from the mapping. A provider can
pass on to the default one:

```java
import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.ISluggableProvider;

import java.util.Map;

public class PrefixProvider implements ISluggableProvider {
    private final ISluggableProvider next;

    public PrefixProvider(ISluggableProvider next) {
        this.next = next;
    }

    @Override
    public String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields) {
        return next.generateSlug(entity, entity instanceof Page ? "page-" + slug : slug, compositeConstraintFields);
    }
}
```

Set it up once the default provider exists:

```java
import com.mewebstudio.springboot.jpa.slug.SlugAutoConfiguration;
import com.mewebstudio.springboot.jpa.slug.SlugRegistry;

// The parameter makes Spring set up the default provider first
@Component
public class SlugProviderSetup {
    public SlugProviderSetup(SlugAutoConfiguration slugs) {
        SlugRegistry.setSluggableProvider(new PrefixProvider(SlugRegistry.getSluggableProvider()));
    }
}
```

A provider that changes the slug other than by a numeric suffix, as this one does, makes its slugs count
as [assigned by hand](#5-handling-slug-generation): they are not generated again when the source changes.

### `SlugListener`

A JPA entity listener that automatically generates slugs for entities before they are persisted or updated. Add via
`@EntityListeners(SlugListener.class)` on your entity.

```java
public final class SlugListener {
    public SlugListener(ObjectProvider<EntityManagerFactory> entityManagerFactory);

    @PrePersist
    @PreUpdate
    public void handle(Object entity);
}
```

Hibernate creates the listener through Spring, which passes the constructor argument. You create it yourself only to
call it from a listener of your own.

### `SlugAutoConfiguration`

Imported by `@EnableSlug`; sets up everything else. A subclass can ask whether a slug is taken:

```java
public class SlugAutoConfiguration {
    protected boolean slugExists(Class<?> entityClass, String slug, Object entityId);

    protected boolean slugExists(Class<?> entityClass, String slug, Object entityId,
                                 Map<String, Object> compositeConstraintFields);
}
```

### `SlugMappingIntegrator`

Reads the mapping of the slugs while Hibernate starts. Hibernate finds it by itself; it is public only for that reason.

### `SlugCascadeListener`

A Hibernate event listener that `SlugAutoConfiguration` registers at start-up if `@EnableSlug(cascade = true)` is set.
Refreshes slugs of dependent entities when the property they are built from changes on an intermediate entity (e.g.
`Category`).

### `SlugOperationException`

Custom exception thrown when errors occur during slug generation.

```java
public class SlugOperationException extends RuntimeException {
    public SlugOperationException();

    public SlugOperationException(String message);

    public SlugOperationException(String message, Exception cause);
}
```

---

## 🛠 Requirements

- Java 17+
- Spring Boot 4.2.x; Spring Boot 3.5.x is still supported
- Spring Data JPA (Hibernate as JPA provider)

The integration tests run against PostgreSQL on both Spring Boot lines:

| Spring Boot | Spring Framework | Hibernate | Tested with |
|-------------|------------------|-----------|-------------|
| 4.2.x       | 7.1              | 7.4       | 4.2.1       |
| 3.5.x       | 6.2              | 6.6       | 3.5.16      |

The same artifact serves both lines. It is compiled against Spring Boot 4.2.

To run the tests yourself (Docker is required):

```shell
mvn verify -Dgpg.skip                  # Spring Boot 4.2
mvn verify -Dgpg.skip -Pspring-boot-3  # Spring Boot 3.5
```

### Limitations

- The slug generator, the slug provider and the cascade dependencies exist once per JVM. If several Spring contexts with
  `@EnableSlug` run in one JVM, the last one started wins, and uniqueness is checked in its database. Tests with
  different contexts should run in separate JVMs.
- The library works with one `EntityManagerFactory`: the only one, the primary one, or else the one with the bean name
  `entityManagerFactory`. If there is none of these, start-up fails with a message that says so.
- Hibernate has to create its entity listeners through Spring. Spring Boot sets this up unless you turn it off.
- Entities that an `EntityManager` of your own persists outside a Spring transaction are compared with the database
  only, not with each other.
- Rolling back to a savepoint does not change what Hibernate has in memory. After that, call `EntityManager.clear()`,
  which also frees the slugs of the discarded entities. Otherwise, Hibernate still inserts entities that were persisted
  after the savepoint and not flushed, so they keep their slugs.
- An entity whose insert was discarded gets a new slug if necessary when you `persist` it again. With `merge`, its slug
  counts as assigned by the application.
- A slug that was generated before a query, and replaced before Hibernate wrote it, is not available to other entities
  until the end of the transaction. They get a suffix.
- The other columns of a unique constraint are compared as the entities have them. If the database rounds or truncates
  values, two of them can become equal only there, and the insert fails at the constraint.

---

## 📝 Changes in 0.1.9

**New**

- `ISluggable` marks the entities with a slug, and [`@Slug`](#slug) the property that holds it. The library no longer
  prescribes property names. Since 0.1.9.
- `@SlugSource` says what a slug is built from. Since 0.1.9.
- `ISluggableProvider` receives the entity itself. Since 0.1.9.
- Start-up fails if an entity with `ISluggable`, `@Slug` or `@SlugSource` would never get a slug, for example because
  `SlugListener` is missing. Since 0.1.9.

**Please read before upgrading**

- Existing entities, generators and providers work without a change, compiled ones included. What
  is [deprecated](#-deprecated-in-019-removed-in-100) gives warnings.
- Entities that never got a slug because something is missing still start, and still get none. A warning at start-up
  names them and says what to add before 1.0.0.
- `spring-boot-starter-data-jpa` is no longer a transitive dependency (it was an open version range). Declare it in your
  application.
- Slugs assigned by the application are kept, on insert as well as when the source changes later. The exception is a
  slug that looks exactly like a generated one, see [Handling Slug Generation](#5-handling-slug-generation).
- A slug from a provider that changes the base slug or uses its own suffix scheme counts as assigned by hand, so it is
  kept when the source changes. Set it to `null` to have it generated again.
- Cascade updates are off unless you set `@EnableSlug(cascade = true)`. They had no effect in 0.1.8, because the refresh
  ran in a transaction that had already completed.
- Errors of the uniqueness check are thrown instead of being treated as "slug is free".
- Numbers, enums, UUIDs and other simple values in the slug source become part of the slug. They used to be dropped.
- A custom generator is applied once per slug. It used to be applied twice, which doubled a prefix, for example. Slugs
  stored that way count as assigned by hand.
- Entity types that share a slug column share their slugs,
  see [Composite Unique Constraints](#4-using-composite-unique-constraints-optional). With a table per class, a parent
  entity no longer gets a suffix because of the slugs of its subclasses. Constraints on columns that the naming strategy
  or a `@Column` names differently are now found.
- `SlugListener` is final and has no no-argument constructor any more; its only constructor takes an
  `ObjectProvider<EntityManagerFactory>`. `SlugAutoConfiguration` takes the `ApplicationContext` and an
  `ObjectProvider<EntityManagerFactory>` (it took only the `ApplicationContext` in 0.1.8), and takes the factory as
  the [limitations](#limitations) describe. `SlugCascadeListener` takes only the `EntityManager`. Everything else that
  was public or protected is still there, also for compiled code. This matters only if you create or extend them
  yourself.

**Fixes**

- `@EntityListeners(SlugListener.class)` no longer prevents start-up on Spring Framework 7.1 (Spring Boot 4.2).
- A slug set before `persist` no longer rolls back the transaction when the database generates the id.
- Entities with the same source that are persisted in one transaction get different slugs.
- Several unique constraints that contain the slug are checked separately.
- `@EnableSlug` works on a class that declares `@Bean` methods.
- Sources and slugs are read from the entity behind a lazy proxy.
- Cascade updates find dependent entities that are nested classes.

---

## ⏳ Deprecated in 0.1.9, removed in 1.0.0

Everything here still works in 0.1.9, with a warning from the compiler. An entity that uses nothing else also starts as
it did with 0.1.8. In these cases a warning in the log says that 1.0.0 will reject it:

| Entity                                                                                        | Behavior, as in 0.1.8                                |
|-----------------------------------------------------------------------------------------------|------------------------------------------------------|
| `ISlugSupport` without `SlugListener`, or with `hibernate.jpa_callbacks.enabled=false`        | No slug is generated. Slugs that you set are kept.   |
| `@SlugField` without `ISlugSupport` or `ISluggable`                                           | No slug is generated.                                |
| `ISlugSupport` with a `slug` that is not persistent itself                                    | Slugs are generated, but not checked for uniqueness. |
| `ISlugSupport` with a `slug` that is mapped with `insertable = false` and `updatable = false` | Slugs are generated, but not stored.                 |

| Deprecated                                           | Migration                                                                             |
|------------------------------------------------------|---------------------------------------------------------------------------------------|
| `ISlugSupport`                                       | Implement `ISluggable`, and mark the `slug` property with `@Slug`.                    |
| `@SlugField`                                         | Replace it with `@SlugSource`. The attributes are the same.                           |
| `ISlugProvider`                                      | Implement `ISluggableProvider`, which receives the entity itself.                     |
| `SlugRegistry.setSlugProvider` and `getSlugProvider` | Use `setSluggableProvider` and `getSluggableProvider`.                                |
| `SlugEntityView`                                     | Implement `ISluggableProvider`, which receives the entity itself instead of the view. |

An entity before:

```java
import com.mewebstudio.springboot.jpa.slug.ISlugSupport;
import com.mewebstudio.springboot.jpa.slug.SlugField;
import com.mewebstudio.springboot.jpa.slug.SlugListener;

@Entity
@EntityListeners(SlugListener.class)
public class Category implements ISlugSupport<Long> {
    @Id
    @GeneratedValue
    private Long id;

    @SlugField
    private String name;

    @Column(unique = true, nullable = false)
    private String slug;

    @Override
    public Long getId() {
        return id;
    }

    @Override
    public String getSlug() {
        return slug;
    }

    @Override
    public void setSlug(String slug) {
        this.slug = slug;
    }
}
```

and after:

```java
import com.mewebstudio.springboot.jpa.slug.ISluggable;
import com.mewebstudio.springboot.jpa.slug.Slug;
import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugSource;

@Entity
@EntityListeners(SlugListener.class)
public class Category implements ISluggable {
    @Id
    @GeneratedValue
    private Long id;

    @SlugSource
    private String name;

    @Slug
    @Column(unique = true, nullable = false)
    private String slug;

    public Long getId() {
        return id;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = slug;
    }
}
```

Nothing changes in the database. An entity can move to the new form on its own, but it cannot use both `@SlugField` and
`@SlugSource`.

---

## 🔁 Other Implementations

[Spring Boot JPA Slug (Kotlin Maven Package)](https://github.com/mewebstudio/spring-boot-jpa-slug-kotlin)

## 🤝 Contributing

I welcome contributions! Please fork this repository, make your changes, and submit a pull request. If you're fixing a
bug, please provide steps to reproduce the issue and the expected behavior.

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.

## 💡 Example Implementations

[Spring Boot JPA Slug - Java Implementation](https://github.com/mewebstudio/spring-boot-jpa-slug-java-impl)

[Spring Boot JPA Slug - Kotlin Implementation](https://github.com/mewebstudio/spring-boot-jpa-slug-kotlin-impl)
