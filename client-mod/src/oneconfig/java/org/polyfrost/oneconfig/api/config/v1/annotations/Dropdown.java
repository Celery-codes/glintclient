package org.polyfrost.oneconfig.api.config.v1.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** One of a list of choices; the field holds the position of the chosen one. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Dropdown {
	String title() default "";

	String description() default "";

	String category() default "";

	String subcategory() default "";

	String[] options() default {};
}
