package cn.zhuatech.mdmstandard;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 上海如静知华信息科技有限公司 · API 默认认证及浏览器安全响应头。 */
@Configuration
public class WebConfiguration implements WebMvcConfigurer {
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private final AccessService access;
    private final MdmStore db;

    public WebConfiguration(AccessService access, MdmStore db) {
        this.access = access;
        this.db = db;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
                response.setHeader("Cache-Control", "no-store");
                response.setHeader("X-Content-Type-Options", "nosniff");
                response.setHeader("X-Frame-Options", "DENY");
                response.setHeader("Referrer-Policy", "no-referrer");
                response.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; object-src 'none'; base-uri 'self'; form-action 'self'");
                if (!(handler instanceof org.springframework.web.method.HandlerMethod method)
                        || !method.getBeanType().getPackageName().startsWith("cn.zhuatech.mdmstandard")) {
                    return true;
                }
                String endpoint = method.getMethod().getName();
                try {
                    // 只有原控制器的两个指定入口可匿名，新增业务控制器默认需要认证。
                    boolean publicEntry=MdmController.class.isAssignableFrom(method.getBeanType())&&("login".equals(endpoint)||"health".equals(endpoint));
                    if (!publicEntry) {
                        request.setAttribute(MdmTypes.Actor.class.getName(), access.authenticate(request.getHeader("Authorization")));
                    }
                    if (("POST".equals(request.getMethod()) && !"logout".equals(endpoint)) || "PUT".equals(request.getMethod())) {
                        long size = request.getContentLengthLong();
                        if (size < 0 || size > MAX_BODY_BYTES) {
                            return error(response, size < 0 ? 411 : 413, size < 0 ? "请求需包含长度" : "请求超过512 KiB");
                        }
                    }
                    return true;
                } catch (MdmException exception) {
                    return error(response, exception.status().value(), exception.getMessage());
                }
            }

            private boolean error(HttpServletResponse response, int status, String message) throws IOException {
                response.setStatus(status);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(db.json(java.util.Map.of("message", message)));
                return false;
            }
        });
    }
}
