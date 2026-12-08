package org.polyfrost.oneconfig.api.config.v1.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** A color on a {@code PolyColor} field. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Color {
	String title() default "";

	String description() default "";

	String category() default "";

	String subcategory() default "";

	/** Whether the color's transparency can be chosen too. */
	boolean alpha() default true;
}
