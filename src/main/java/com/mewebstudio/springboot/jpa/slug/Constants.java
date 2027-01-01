package com.mewebstudio.springboot.jpa.slug;

import java.util.regex.Pattern;

/**
 * Package-level constants shared across slug generation components.
 */
public final class Constants {
    /**
     * Only holds static members.
     */
    private Constants() {
    }

    /**
     * How many numeric suffixes ({@code -2}, {@code -3}, ...) are tried before slug generation gives up.
     */
    static final int MAX_SLUG_ATTEMPTS = 100;

    /**
     * Matches valid Java/JPA identifiers — what a cascade dependency accepts as an entity or field name.
     */
    public static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*");
}
