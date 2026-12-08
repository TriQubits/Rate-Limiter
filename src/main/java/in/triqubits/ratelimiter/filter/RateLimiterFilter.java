package in.triqubits.ratelimiter.filter;

import in.triqubits.ratelimiter.configs.RateLimiterProperties;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class RateLimiterFilter implements Filter, Ordered {

    private final RateLimiterProperties properties;

    public RateLimiterFilter(RateLimiterProperties properties) {
        this.properties = properties;
    }

    @Override
    public int getOrder() {
        return this.properties.getOrder();
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest httpServletRequest = (HttpServletRequest) request;
        HttpServletResponse httpServletResponse = (HttpServletResponse) response;

        System.out.println("The order of the filter is : " + this.getOrder());
        System.out.println("This is a Rate Limiter Filter");

        chain.doFilter(httpServletRequest, httpServletResponse);
    }
}
