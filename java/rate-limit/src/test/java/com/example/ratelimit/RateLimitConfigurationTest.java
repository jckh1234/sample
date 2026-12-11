package com.example.ratelimit;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

class RateLimitConfigurationTest {
    @Test
    void schedulingIsEnabledOnTheConfiguration() throws Exception {
        assertNotNull(RateLimitConfiguration.class.getAnnotation(EnableScheduling.class));
        assertTrue(WebMvcConfigurer.class.isAssignableFrom(RateLimitConfiguration.class));

        Method evictExpired = RateLimitInterceptor.class.getMethod("evictExpired");
        Scheduled scheduled = evictExpired.getAnnotation(Scheduled.class);
        assertNotNull(scheduled);
        assertEquals(60000L, scheduled.fixedDelay());
        assertEquals(RateLimitInterceptor.WINDOW_MS, scheduled.fixedDelay());
    }

    @Test
    void samplePathReturns429AfterSixtyRequests() throws Exception {
        AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestWebConfig.class);
        context.refresh();
        try {
            MockMvc mockMvc = webAppContextSetup(context).build();
            String address = "203.0.113.8";
            for (int i = 0; i < RateLimitInterceptor.LIMIT; i++) {
                mockMvc.perform(get("/api/xyz").with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }))
                        .andExpect(status().isOk())
                        .andExpect(content().string("ok"))
                        .andExpect(header().doesNotExist("Retry-After"));
            }

            mockMvc.perform(get("/api/xyz").with(request -> {
                request.setRemoteAddr(address);
                return request;
            }))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", "60"));

            mockMvc.perform(get("/api/xyz/child").with(request -> {
                request.setRemoteAddr(address);
                return request;
            }))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().string("Retry-After", "60"));

            mockMvc.perform(get("/other").with(request -> {
                request.setRemoteAddr(address);
                return request;
            }))
                    .andExpect(status().isOk())
                    .andExpect(content().string("other"));

            mockMvc.perform(get("/api/xyz").with(request -> {
                request.setRemoteAddr("203.0.113.9");
                return request;
            }))
                    .andExpect(status().isOk())
                    .andExpect(content().string("ok"));
        } finally {
            if (context.isActive()) {
                context.close();
            }
        }
    }

    @Configuration
    @EnableWebMvc
    @Import(RateLimitConfiguration.class)
    static class TestWebConfig {
        @Bean
        SampleController sampleController() {
            return new SampleController();
        }
    }

    @RestController
    static class SampleController {
        @GetMapping("/api/xyz")
        public String xyz() {
            return "ok";
        }

        @GetMapping("/api/xyz/child")
        public String child() {
            return "child";
        }

        @GetMapping("/other")
        public String other() {
            return "other";
        }
    }
}
