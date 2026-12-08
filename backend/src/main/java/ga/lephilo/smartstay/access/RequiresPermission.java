package ga.lephilo.smartstay.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Guards a controller (class) or endpoint (method) with the editable permission matrix.
 * A method annotation overrides the class one. Checked by {@link PermissionInterceptor}.
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

	Module module();

	Perm level() default Perm.VIEW;
}
