package ga.lephilo.smartstay.assistant;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.assistant.ToolTokens.Grant;
import ga.lephilo.smartstay.common.ApiException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where the Python service runs Philo's tools. Not for browsers: the caller must be on this machine or a private
 * network (the docker network), and must hold the token minted for the turn. The tool then runs as the person
 * in the chat, so the same services and checks apply as in the app.
 */
@RestController
public class AssistantToolController {

	private final ToolTokens tokens;
	private final AssistantTools tools;

	public AssistantToolController(ToolTokens tokens, AssistantTools tools) {
		this.tokens = tokens;
		this.tools = tools;
	}

	@PostMapping("/internal/assistant/tools/{name}")
	public Map<String, Object> run(@PathVariable String name, @RequestHeader(name = "X-Assistant-Token", required = false) String token,
			@RequestBody(required = false) Map<String, Object> args, HttpServletRequest request) {
		if (!privateAddress(request.getRemoteAddr())) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Not available from here");
		}
		Grant grant = tokens.find(token)
			.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "invalid-tool-token", "This turn's token is unknown or expired"));
		SecurityContext previous = SecurityContextHolder.getContext();
		try {
			if (grant.user() != null) {
				SecurityContext ctx = SecurityContextHolder.createEmptyContext();
				ctx.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(grant.user(), null,
						List.of(new SimpleGrantedAuthority("ROLE_" + grant.user().role().name()))));
				SecurityContextHolder.setContext(ctx);
			}
			AssistantTools.Outcome out = tools.run(name, args == null ? Map.of() : args, grant);
			Map<String, Object> body = new java.util.HashMap<>();
			body.put("result", out.result());
			body.put("card", out.card());
			body.put("escalated", out.escalated());
			return body;
		}
		finally {
			SecurityContextHolder.setContext(previous);
		}
	}

	private static boolean privateAddress(String ip) {
		try {
			InetAddress a = InetAddress.getByName(ip);
			return a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress();
		}
		catch (UnknownHostException ex) {
			return false;
		}
	}
}
