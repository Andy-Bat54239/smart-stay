package ga.lephilo.smartstay.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.convert.converter.ConverterFactory;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import ga.lephilo.smartstay.access.PermissionInterceptor;

@Configuration
public class WebConfig implements WebMvcConfigurer {

	private final PermissionInterceptor permissionInterceptor;

	public WebConfig(PermissionInterceptor permissionInterceptor) {
		this.permissionInterceptor = permissionInterceptor;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(permissionInterceptor).addPathPatterns("/api/**");
	}

	/** Lets query parameters and path variables use the wire form of {@link WireEnum}s. */
	@Override
	@SuppressWarnings({ "unchecked", "rawtypes" })
	public void addFormatters(FormatterRegistry registry) {
		registry.addConverterFactory(new ConverterFactory<String, Enum>() {
			@Override
			public <T extends Enum> Converter<String, T> getConverter(Class<T> type) {
				if (WireEnum.class.isAssignableFrom(type)) {
					return source -> (T) WireEnum.parse((Class) type, source);
				}
				return source -> (T) Enum.valueOf(type, source.trim().toUpperCase());
			}
		});
	}
}
