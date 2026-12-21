package io.github.amandev101.httpserver;

/** Turns a request into a response. Implemented as a lambda: req -> HttpResponse.text(...). */
@FunctionalInterface
public interface Handler {
    HttpResponse handle(HttpRequest request) throws Exception;
}