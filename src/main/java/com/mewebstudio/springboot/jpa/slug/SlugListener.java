package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SessionImplementor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.orm.jpa.SharedEntityManagerCreator;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * JPA entity listener for generating and updating slugs on entities that implement {@link ISluggable}.
 *
 * <p>Supports two slug source modes (evaluated in priority order):</p>
 * <ol>
 *   <li>Class-level {@code @SlugSource(fields = {"f1", "f2"})} — joins multiple property values (dot-notation
 *       supported).</li>
 *   <li>Property-level {@code @SlugSource} — uses the value of one property.</li>
 * </ol>
 *
 * <p>A slug is regenerated only when the slug source value changes, and only if it was generated from the previous
 * value. A slug assigned by the application is kept, see {@link #handle}.</p>
 *
 * <p>Hibernate asks Spring to create this class, and Spring passes the constructor argument. That happens while the
 * {@link EntityManagerFactory} is still being built, so the argument is a handle that resolves the factory later:
 * asking for the factory itself at that point is a circular reference.</p>
 *
 * @see ISluggable
 * @see Slug
 * @see SlugSource
 * @see SlugUtil
 * @see SlugRegistry
 * @see SlugOperationException
 */
public final class SlugListener {
    /**
     * Reports slug sources that cannot be used.
     */
    private static final Log logger = LogFactory.getLog(SlugListener.class);

    /**
     * Provides the factory once it is needed.
     */
    private final ObjectProvider<EntityManagerFactory> entityManagerFactory;

    /**
     * The factory and what belongs to it. Resolved on first use, never during start-up.
     */
    private volatile Jpa jpa;

    /**
     * The factory of the application, and the entity manager that takes part in the current transaction. The listener
     * owns neither and must not close them.
     *
     * @param factory       The factory.
     * @param entityManager A shared entity manager, used to find out what is stored for an updated entity.
     */
    private record Jpa(EntityManagerFactory factory, EntityManager entityManager) {
    }

    /**
     * Creates the listener. Spring calls this when Hibernate asks for it.
     *
     * @param entityManagerFactory Provides the {@link EntityManagerFactory} once it is needed.
     */
    public SlugListener(ObjectProvider<EntityManagerFactory> entityManagerFactory) {
        this.entityManagerFactory = entityManagerFactory;
    }

    /**
     * Handles the slug generation and update logic for entities that implement {@link ISluggable}. This method is
     * invoked before persisting or updating an entity. Other entities are ignored.
     *
     * <p>An empty slug is always generated. A slug that is already set is regenerated only when the slug source changed
     * and the slug was generated from the previous source. Any other slug was chosen by the application, or its origin
     * is unknown; it is kept. The application can clear it to have it generated again.</p>
     *
     * @param entity The entity instance being processed.
     * @throws SlugOperationException If slug generation fails or the generated slug is invalid.
     */
    @PrePersist
    @PreUpdate
    public void handle(Object entity) {
        if (!(entity instanceof ISluggable sluggable)) return;

        try {
            SlugMappings mappings = SlugMappings.of(jpa().factory);
            // An entity of the former model can have a slug that is not mapped to a column
            SlugMapping mapping = mappings.find(entity.getClass());
            SlugColumn column = mapping == null ? null : mapping.column();

            String sourceValue = findSlugFieldValue(entity);
            String slug = mappings.slugOf(sluggable);
            SlugTransaction transaction = SlugTransaction.current();
            // Hibernate also calls this method for flushes that it does not carry out in the end.
            boolean isUnwritten = column != null && transaction != null
                && transaction.isGenerated(sluggable, column, slug);
            // The application can discard an insert, and save the entity again later.
            boolean isMissing = slug == null || slug.isBlank()
                || column != null && transaction != null && transaction.isDiscarded(sluggable, column, slug);
            boolean isGenerated = sourceValue != null && !sourceValue.isBlank()
                && (isMissing || isSlugOutdated(sluggable, slug, sourceValue, isUnwritten, mappings));
            if (isGenerated) {
                mappings.setSlug(sluggable, generateSlug(sluggable, sourceValue, mappings));
            }
            if (column != null && transaction != null) {
                transaction.reserve(sluggable, mappings, isGenerated || isUnwritten);
            }
        } catch (Exception e) {
            throw new SlugOperationException("SlugListener failed: " + e.getMessage(), e);
        }
    }

    /**
     * Returns the factory and its shared entity manager. Hibernate creates this listener before the factory is ready,
     * so they cannot be resolved earlier. Threads that come here at the same time can each build a pair; the pairs are
     * interchangeable.
     *
     * @return The factory and the entity manager.
     */
    private Jpa jpa() {
        Jpa result = jpa;
        if (result == null) {
            EntityManagerFactory factory = EntityManagerFactories.require(entityManagerFactory);
            result = new Jpa(factory, SharedEntityManagerCreator.createSharedEntityManager(factory));
            jpa = result;
        }
        return result;
    }

    /**
     * Checks if the slug of an entity still is the one generated from the previous source, while the source has moved
     * on. A slug that the application changed in this update is never outdated.
     *
     * @param entity         The entity instance being processed.
     * @param slug           The current slug of the entity.
     * @param newSourceValue The new slug source value derived from the entity's annotated fields.
     * @param isUnwritten    Whether the library generated the slug, but it has not been written yet.
     * @param mappings       The slug mappings of the entity manager.
     * @return True if the current slug belongs to a previous source value, false if it has to be kept.
     */
    private boolean isSlugOutdated(
        ISluggable entity, String slug, String newSourceValue, boolean isUnwritten, SlugMappings mappings
    ) {
        if (isGeneratedFrom(slug, newSourceValue)) return false;
        if (isUnwritten) return true;

        // Related entities can change in the same flush, so the previous source needs their last written state, too.
        SessionImplementor session = jpa().entityManager.contains(entity)
            ? jpa().entityManager.unwrap(SessionImplementor.class)
            : null;
        ISluggable stored = findStoredState(entity, session, mappings);
        if (stored == null) return false;
        // The stored copy has no slug if it is not mapped to a column, so there is nothing to compare
        boolean isStoredSlug = mappings.find(entity.getClass()) == null || slug.equals(mappings.slugOf(stored));
        return isStoredSlug && isGeneratedFromPrevious(slug, stored, value -> {
            Object previous = session == null ? null : EntityStates.lastWrittenState(session, value);
            return previous == null ? value : previous;
        });
    }

    /**
     * Returns a separate instance that carries the entity's last written state. An entity that the current transactional
     * {@link EntityManager} does not manage is either about to be persisted or belongs to an application-managed
     * {@code EntityManager}. The database tells the two apart, unless there is no id yet.
     *
     * @param entity   The entity instance being processed.
     * @param session  The session that manages the entity, or null if the current one does not.
     * @param mappings The slug mappings of the entity manager.
     * @return The instance, or null if the entity is new or its stored state is unknown.
     */
    private ISluggable findStoredState(ISluggable entity, SessionImplementor session, SlugMappings mappings) {
        if (session != null) return (ISluggable) EntityStates.lastWrittenState(session, entity);
        Object id = mappings.idOf(entity);
        return id == null ? null : jpa().entityManager.find(entity.getClass(), id);
    }

    /**
     * Resolves the slug source string from an entity.
     *
     * <p>Priority:</p>
     * <ol>
     *   <li>Class-level {@code @SlugSource(fields = {"f1", "f2"})} — joins resolved property values.</li>
     *   <li>Property-level {@code @SlugSource} — returns the value of that property.</li>
     * </ol>
     *
     * @param entity The entity from which to resolve the slug source.
     * @return The resolved slug source string, or null if not found.
     * @throws SlugOperationException if a source does not exist, cannot be read, or is declared in contradictory ways.
     */
    public static String findSlugFieldValue(Object entity) {
        return findSlugFieldValue(entity, UnaryOperator.identity());
    }

    /**
     * Resolves the slug source string like the public method, but reads every object on the way through a view. A view
     * that returns the previous state of changed entities yields the previous slug source.
     *
     * @param entity The entity from which to resolve the slug source. A lazy proxy is loaded.
     * @param view   Returns the instance to read instead of the one that it receives.
     * @return The resolved slug source string, or null if there is none.
     * @throws SlugOperationException if a source does not exist, cannot be read, or is declared in contradictory ways.
     */
    static String findSlugFieldValue(Object entity, UnaryOperator<Object> view) {
        Object target = withoutProxy(entity);
        SlugSources sources = SlugSources.of(target.getClass());
        if (!sources.paths().isEmpty()) {
            List<String> parts = sources.paths().stream()
                .map(path -> resolveFieldByPath(target, path, view))
                .filter(value -> value != null && !value.isBlank())
                .toList();
            return parts.isEmpty() ? null : String.join(sources.separator(), parts);
        }

        for (Field field : sources.fields()) {
            field.setAccessible(true);
            try {
                String value = toSlugText(field.get(target), field.getName());
                if (value != null && !value.isBlank()) return value;
            } catch (IllegalAccessException e) {
                throw new SlugOperationException("Unable to access slug source: " + field.getName(), e);
            }
        }
        return null;
    }

    /**
     * Generates a unique slug with the generator and the provider of the application.
     *
     * @param entity      The entity that is going to have the slug.
     * @param sourceValue The text to build it from.
     * @param mappings    The slug mappings of its entity manager.
     * @return The slug. It is not blank.
     * @throws SlugOperationException if the generator or the provider returns nothing usable.
     */
    static String generateSlug(ISluggable entity, String sourceValue, SlugMappings mappings) {
        String base = SlugUtil.generate(sourceValue);
        if (base == null || base.isBlank()) {
            throw new SlugOperationException("Generated base slug is null or blank for value: " + sourceValue);
        }

        String slug = SlugRegistry.getSluggableProvider()
            .generateSlug(entity, base, mappings.constraintFieldsOf(entity));
        if (slug == null || slug.isBlank()) {
            throw new SlugOperationException("Generated slug is blank for base: " + base);
        }
        return slug;
    }

    /**
     * Returns the entity behind a lazy proxy, and loads it if necessary. A proxy has neither the values of the fields
     * nor the annotations of the entity class.
     *
     * @param object An entity, a proxy, or any other object.
     * @return The entity. Other objects are returned as they are.
     */
    private static Object withoutProxy(Object object) {
        Hibernate.initialize(object);
        return Hibernate.unproxy(object);
    }

    /**
     * Tells whether a slug is what the library generates for a source value: the plain slug, or the slug with one of the
     * numeric suffixes that make it unique. Everything else was chosen by the application.
     *
     * @param slug        The slug to check.
     * @param sourceValue The source value that it may stem from.
     * @return True if it does.
     */
    static boolean isGeneratedFrom(String slug, String sourceValue) {
        if (sourceValue == null) return false;
        String base = SlugUtil.generate(sourceValue);
        if (base == null || base.isBlank()) return false;
        if (slug.equals(base)) return true;
        if (!slug.startsWith(base + "-")) return false;
        try {
            int suffix = Integer.parseInt(slug.substring(base.length() + 1));
            return suffix >= 2 && suffix <= Constants.MAX_SLUG_ATTEMPTS + 1 && slug.equals(base + "-" + suffix);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Tells whether a slug is what the library generated for the previous state of an entity.
     *
     * @param slug   The slug to check.
     * @param stored The previous state of the entity.
     * @param view   Returns the previous state of related entities, see {@link #findSlugFieldValue(Object,
     *               UnaryOperator)}.
     * @return True if it is. False if the previous source cannot be read: a slug of unknown origin is kept.
     */
    static boolean isGeneratedFromPrevious(String slug, Object stored, UnaryOperator<Object> view) {
        return isGeneratedFrom(slug, findPreviousSource(stored, view));
    }

    /**
     * Reads the slug source of the previous state of an entity.
     *
     * @param stored The previous state of the entity.
     * @param view   Returns the previous state of related entities, see {@link #findSlugFieldValue(Object,
     *               UnaryOperator)}.
     * @return The source, or null if it is empty or cannot be read. The latter is logged.
     */
    static String findPreviousSource(Object stored, UnaryOperator<Object> view) {
        try {
            return findSlugFieldValue(stored, view);
        } catch (SlugOperationException e) {
            logger.warn("The slug of a " + stored.getClass().getName()
                + " is kept, because its previous source is unknown", e);
            return null;
        }
    }

    /**
     * Resolves a dot-notation field path (e.g. {@code "category.name"}) on an entity via getter/field reflection.
     *
     * <ul>
     *   <li>If a segment (getter or field) does not exist on the class, throws {@link SlugOperationException}.</li>
     *   <li>If a segment exists but its runtime value is {@code null}, returns {@code null} so the caller can skip this
     *       path.</li>
     * </ul>
     *
     * @param entity The root entity to start traversal from.
     * @param path   Dot-notation path such as {@code "title"} or {@code "category.name"}.
     * @return The resolved value as text, or {@code null} if an intermediate value is {@code null} at runtime.
     * @throws SlugOperationException if any segment is not found in the class hierarchy.
     */
    public static String resolveFieldByPath(Object entity, String path) {
        return resolveFieldByPath(entity, path, UnaryOperator.identity());
    }

    /**
     * Resolves a path like the public method, but reads every object on the way through a view.
     *
     * @param entity The root entity to start traversal from.
     * @param path   Dot-notation path such as {@code "title"} or {@code "category.name"}.
     * @param view   Returns the instance to read instead of the one that it receives.
     * @return The resolved value as text, or null if there is none on the way.
     */
    private static String resolveFieldByPath(Object entity, String path, UnaryOperator<Object> view) {
        Object current = entity;
        for (String part : path.split("\\.", -1)) {
            Object value = resolveSegment(current, part, path);
            if (value == null) return null;
            current = view.apply(value);
        }
        return toSlugText(current, path);
    }

    /**
     * Converts a slug source value to text: strings, characters, numbers, booleans, enums (by name), UUIDs and
     * {@code java.time} values.
     *
     * @param value The value.
     * @param path  The path that led to it, for the log.
     * @return The text, or null for no value. Anything else, such as an entity or a collection, has no usable text form
     * and is skipped with a warning.
     */
    private static String toSlugText(Object value, String path) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal.toPlainString();
        if (value instanceof Enum<?> constant) return constant.name();
        if (value instanceof CharSequence || value instanceof Character || value instanceof Number
            || value instanceof Boolean || value instanceof UUID || value instanceof TemporalAccessor) {
            return value.toString();
        }
        logger.warn("Slug source '" + path + "' is ignored: " + value.getClass().getName()
            + " is not supported as a slug source");
        return null;
    }

    /**
     * Resolves a single path segment. Tries the Java-style getter first, then falls back to direct field access.
     *
     * @param source   The object to read from. It can be a lazy proxy.
     * @param name     The name of the property.
     * @param fullPath The path that the segment belongs to, for error messages.
     * @return The value, or null if the property has none.
     * @throws SlugOperationException if there is neither a getter nor a field of that name, or if reading it fails.
     */
    private static Object resolveSegment(Object source, String name, String fullPath) {
        Object object = withoutProxy(source);
        String type = object.getClass().getSimpleName();
        String getterName = "get" + (name.isEmpty() ? "" : Character.toUpperCase(name.charAt(0)) + name.substring(1));

        Method getter;
        try {
            getter = object.getClass().getMethod(getterName);
        } catch (NoSuchMethodException e) {
            getter = null;
        }

        if (getter != null) {
            try {
                return getter.invoke(object);
            } catch (InvocationTargetException e) {
                throw new SlugOperationException("Slug source path '" + fullPath + "': '" + getterName
                    + "' threw an exception on " + type + ": " + e.getCause().getMessage(), e);
            } catch (Exception e) {
                throw new SlugOperationException("Slug source path '" + fullPath + "': error invoking '" + getterName
                    + "' on " + type + ": " + e.getMessage(), e);
            }
        }

        // Fall back to direct field access
        Field field = findFieldInHierarchy(object.getClass(), name);
        if (field == null) {
            throw new SlugOperationException(
                "Slug source path '" + fullPath + "': property '" + name + "' not found on " + type);
        }
        field.setAccessible(true);
        try {
            return field.get(object);
        } catch (IllegalAccessException e) {
            throw new SlugOperationException("Slug source path '" + fullPath + "': unable to access field '" + name
                + "' on " + type + ": " + e.getMessage(), e);
        }
    }

    /**
     * Finds a field with the given name in the class hierarchy of the specified class.
     *
     * @param type The class to start searching from.
     * @param name The name of the field to find.
     * @return The {@link Field} if found, or null if not found in the class hierarchy.
     */
    public static Field findFieldInHierarchy(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().equals(name)) return field;
            }
        }
        return null;
    }
}
