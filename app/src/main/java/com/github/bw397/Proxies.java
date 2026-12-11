package com.github.bw397;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Finds the proxy to use for a URL. It may be configured with Java's system properties such as
 * {@code https.proxyHost}, or else the environment variables that curl uses, or else in the desktop's
 * settings. Java handles the first and last of those itself.
 */
final class Proxies {
    static {
        // Java reads these only once, when networking is first used.
        setDefault("java.net.useSystemProxies", "true");
        // Otherwise Java won't give a proxy a password when the URL is https.
        setDefault("jdk.http.auth.tunneling.disabledSchemes", "");
    }

    private final Map<String, String> environment;

    Proxies(Map<String, String> environment) {
        this.environment = environment;
    }

    private static void setDefault(String property, String value) {
        if (System.getProperty(property) == null) {
            System.setProperty(property, value);
        }
    }

    void configure(HttpClient.Builder builder) {
        ProxySelector fallback = ProxySelector.getDefault();
        builder.proxy(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return Proxies.this.select(uri, fallback);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException e) {
                if (fallback != null) {
                    fallback.connectFailed(uri, address, e);
                }
            }
        });
        if (!hasPassword()) {
            return; // As having no answer for the proxy would make Java throw something obscure.
        }
        builder.authenticator(new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return getRequestorType() == RequestorType.PROXY
                        ? password(getRequestingHost(), getRequestingPort()) : null;
            }
        });
    }

    List<Proxy> select(URI uri, ProxySelector fallback) {
        if (System.getProperty(uri.getScheme() + ".proxyHost") == null) {
            Optional<URI> proxy = fromEnvironment(uri.getScheme());
            if (proxy.isPresent()) {
                return List.of(isExcluded(uri) ? Proxy.NO_PROXY : new Proxy(Proxy.Type.HTTP,
                        InetSocketAddress.createUnresolved(proxy.get().getHost(), port(proxy.get()))));
            }
        }
        return fallback == null ? List.of(Proxy.NO_PROXY) : fallback.select(uri);
    }

    /** The proxy that the environment gives for a scheme, if it's of a kind that Java can use. */
    private Optional<URI> fromEnvironment(String scheme) {
        String value = variable(scheme + "_proxy").or(() -> variable("all_proxy")).orElse("");
        try {
            URI proxy = URI.create(value.contains("://") ? value : "http://" + value);
            return "http".equalsIgnoreCase(proxy.getScheme()) && proxy.getHost() != null
                    ? Optional.of(proxy) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Optional<String> variable(String name) {
        return Optional.ofNullable(environment.get(name)).filter(v -> !v.isBlank())
                .or(() -> Optional.ofNullable(environment.get(name.toUpperCase()))
                        .filter(v -> !v.isBlank()))
                .map(String::strip);
    }

    private static int port(URI proxy) {
        return proxy.getPort() >= 0 ? proxy.getPort() : 80;
    }

    private boolean isExcluded(URI uri) {
        String host = uri.getHost().toLowerCase();
        if (host.equals("localhost")) {
            return true;
        }
        for (String entry : variable("no_proxy").orElse("").toLowerCase().split("[,\\s]+")) {
            String domain = entry.replaceFirst("^\\*?\\.", "");
            if (entry.equals("*")
                    || !domain.isEmpty() && (host.equals(domain) || host.endsWith("." + domain))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPassword() {
        return List.of("https", "http").stream().anyMatch(scheme ->
                System.getProperty(scheme + ".proxyUser") != null
                        || fromEnvironment(scheme).map(URI::getRawUserInfo).isPresent());
    }

    /** The user name and password for a proxy, or null if they aren't configured. */
    PasswordAuthentication password(String host, int port) {
        List<String> schemes = List.of("https", "http");
        List<PasswordAuthentication> found = new ArrayList<>();
        for (String scheme : schemes) {
            fromEnvironment(scheme)
                    .filter(p -> p.getHost().equalsIgnoreCase(host) && port(p) == port)
                    .map(URI::getRawUserInfo)
                    .ifPresent(info -> {
                        String[] parts = info.split(":", 2);
                        found.add(new PasswordAuthentication(decode(parts[0]),
                                decode(parts.length > 1 ? parts[1] : "").toCharArray()));
                    });
        }
        for (String scheme : schemes) {
            String user = System.getProperty(scheme + ".proxyUser");
            // Only for the proxy that they're meant for.
            if (user != null && host.equalsIgnoreCase(System.getProperty(scheme + ".proxyHost"))) {
                found.add(new PasswordAuthentication(user,
                        System.getProperty(scheme + ".proxyPassword", "").toCharArray()));
            }
        }
        return found.isEmpty() ? null : found.getFirst();
    }

    private static String decode(String text) {
        return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
    }
}
