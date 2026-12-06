package ga.lephilo.smartstay.access;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Enforces {@link RequiresPermission} against the permission matrix on every API call. */
@Component
public class PermissionInterceptor implements HandlerInterceptor {

	private final PermissionService permissions;

	public PermissionInterceptor(PermissionService permissions) {
		this.permissions = permissions;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (!(handler instanceof HandlerMethod method)) {
			return true;
		}
		RequiresPermission rule = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), RequiresPermission.class);
		if (rule == null) {
			rule = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), RequiresPermission.class);
		}
		if (rule == null) {
			return true;
		}
		SessionUser user = CurrentUser.require();
		if (!permissions.allows(user.role(), rule.module(), rule.level())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden",
					"Your role can't " + (rule.level() == Perm.EDIT ? "change" : "open") + " " + rule.module().wire());
		}
		return true;
	}
}
