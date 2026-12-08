package org.polyfrost.oneconfig.api.config.v1.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** An on/off option on a {@code boolean} field, drawn as a box. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Checkbox {
	String title() default "";

	String description() default "";

	String category() default "";

	String subcategory() default "";
}
