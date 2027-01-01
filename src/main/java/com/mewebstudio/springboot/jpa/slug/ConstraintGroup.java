package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.type.Type;

import java.util.Map;
import java.util.Objects;

/**
 * What an entity has in the other columns of one unique constraint of its slug. Two entities compete for a slug if they
 * match. Without other columns, the slug has to be unique on its own, and all entities match.
 *
 * @param values The values by column name.
 * @param types  Hibernate's types of these values by column name.
 */
record ConstraintGroup(Map<String, Object> values, Map<String, Type> types) {
    /**
     * Compares the values with those of another entity.
     *
     * @param other What the other entity has.
     * @return True if it is about the same columns, and has equal values in all of them.
     */
    boolean matches(ConstraintGroup other) {
        return values.keySet().equals(other.values.keySet()) && contains(other.values);
    }

    /**
     * Compares some values.
     *
     * @param others Values by column name.
     * @return True if the entity has equal values in all of these columns. Hibernate decides what is equal: for the
     * database, 1.0 and 1.00 are the same number, although they are different objects.
     */
    boolean contains(Map<String, Object> others) {
        return others.entrySet().stream().allMatch(entry -> {
            Type type = types.get(entry.getKey());
            if (type == null) return false;
            Object value = values.get(entry.getKey());
            Object other = entry.getValue();
            return Objects.equals(value, other)
                || value != null && type.getReturnedClass().isInstance(other) && type.isEqual(value, other);
        });
    }
}
