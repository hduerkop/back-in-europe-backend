package io.nw.backineurope.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiAccessFilterTest {
    @Test void requiresConfiguredKeyAndRejectsBadCredentials() throws Exception {
        assertThrows(IllegalStateException.class, () -> new ApiAccessFilter("", true));
        ApiAccessFilter filter = new ApiAccessFilter("test-key", true);
        for (String endpoint : new String[]{"/chat", "/translations"}) {
            for (String credential : new String[]{"", "Bearer wrong", "Basic test-key"}) {
                MockHttpServletRequest request = new MockHttpServletRequest("GET", endpoint);
                request.addHeader("Authorization", credential);
                MockHttpServletResponse response = new MockHttpServletResponse();
                filter.doFilter(request, response, new MockFilterChain());
                assertEquals(401, response.getStatus());
            }
            MockHttpServletRequest request = new MockHttpServletRequest("GET", endpoint);
            request.addHeader("Authorization", "Bearer test-key");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(200, response.getStatus());
        }
    }

    @Test void boundsRequestsIncludingUnauthenticatedOnes() throws Exception {
        ApiAccessFilter filter = new ApiAccessFilter("test-key", true);
        for (int i = 0; i < 21; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/translations");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(i < 20 ? 401 : 429, response.getStatus());
        }
    }
}
