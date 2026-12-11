package com.github.bw397;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProxiesTest {
    private static final ProxySelector FALLBACK =
            ProxySelector.of(InetSocketAddress.createUnresolved("fallback", 1));

    /** The host and port of the proxy for a URL, or "direct". */
    private static String proxy(String url, Map<String, String> environment) {
        Proxy proxy = new Proxies(environment).select(URI.create(url), FALLBACK).getFirst();
        return proxy.address() instanceof InetSocketAddress address
                ? address.getHostString() + ":" + address.getPort() : "direct";
    }

    @Test
    void environmentGivesProxy() {
        String url = "https://github.com/x";
        assertEquals("p:8080", proxy(url, Map.of("https_proxy", "http://p:8080")));
        assertEquals("p:8080", proxy(url, Map.of("HTTPS_PROXY", "http://u:pw@p:8080/")));
        assertEquals("p:8080", proxy(url, Map.of("ALL_PROXY", "p:8080")));
        assertEquals("p:80", proxy(url, Map.of("https_proxy", "http://p")));
        assertEquals("p:1", proxy(url, Map.of("https_proxy", "p:1", "all_proxy", "q:2")));
    }

    @Test
    void otherwiseJavaDoes() {
        String url = "https://github.com/x";
        assertEquals("fallback:1", proxy(url, Map.of()));
        assertEquals("fallback:1", proxy(url, Map.of("http_proxy", "p:1", "no_proxy", "*")));
        assertEquals("fallback:1", proxy(url, Map.of("https_proxy", "")));
        assertEquals("fallback:1", proxy(url, Map.of("https_proxy", "http://not a url")));
        assertEquals("fallback:1", proxy(url, Map.of("https_proxy", "socks5://p:1")));
    }

    @Test
    void someHostsAreExcluded() {
        for (String excluded : new String[] {"*", "github.com", "x.org, GitHub.com", ".github.com",
                "*.github.com"}) {
            assertEquals("direct", proxy("https://api.github.com/x",
                    Map.of("https_proxy", "p:1", "no_proxy", excluded)), excluded);
        }
        for (String other : new String[] {"", ",", "hub.com", "www.github.com"}) {
            assertEquals("p:1", proxy("https://api.github.com/x",
                    Map.of("https_proxy", "p:1", "NO_PROXY", other)), other);
        }
        assertEquals("direct", proxy("http://localhost:99/x", Map.of("http_proxy", "p:1")));
    }

    @Test
    void passwordIsOnlyForItsProxy() {
        Proxies proxies = new Proxies(Map.of("https_proxy", "http://me:a%40b+c@p:1"));
        assertEquals("me", proxies.password("p", 1).getUserName());
        assertEquals("a@b+c", new String(proxies.password("p", 1).getPassword()));
        assertNull(proxies.password("p", 2));
        assertNull(proxies.password("q", 1));
    }

    @Test
    void requestsGoThroughProxyWithPassword() throws Exception {
        String expected = "Basic " + Base64.getEncoder().encodeToString("me:secret".getBytes());
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            if (expected.equals(exchange.getRequestHeaders().getFirst("Proxy-Authorization"))) {
                byte[] body = exchange.getRequestURI().toString().getBytes();
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } else {
                exchange.getResponseHeaders().set("Proxy-Authenticate", "Basic realm=\"x\"");
                exchange.sendResponseHeaders(407, -1);
            }
            exchange.close();
        });
        server.start();
        HttpClient.Builder builder = HttpClient.newBuilder();
        new Proxies(Map.of("http_proxy",
                "http://me:secret@localhost:" + server.getAddress().getPort())).configure(builder);
        try (HttpClient client = builder.build()) {
            // It's the proxy that answers: there's no such host.
            assertEquals("http://nvimg.invalid/x", client.send(
                    HttpRequest.newBuilder(URI.create("http://nvimg.invalid/x")).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
        } finally {
            server.stop(0);
        }
    }
}
