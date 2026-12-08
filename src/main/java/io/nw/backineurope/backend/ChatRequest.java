package io.nw.backineurope.backend;

import java.util.List;

record ChatRequest(String character, String language, String message, List<Turn> history) {
    record Turn(String role, String content) {}
}
