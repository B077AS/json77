package io.github.b077as.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonSerializer;
import io.github.b077as.json.bind.Inclusion;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The usual Gson setup for LocalDateTime needs no counterpart in json77. */
class GsonMigrationTest {

    static final class Event {
        String name;
        LocalDateTime at;
        String note;
        List<LocalDateTime> history;
    }

    @Test
    void sameOutputAsTheUsualGsonBuilderWithoutAnyAdapter() {
        Gson gson = new GsonBuilder()
                .setPrettyPrinting()
                .registerTypeAdapter(LocalDateTime.class,
                        (JsonSerializer<LocalDateTime>) (src, typeOfSrc, context) ->
                                context.serialize(src.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)))
                .registerTypeAdapter(LocalDateTime.class,
                        (JsonDeserializer<LocalDateTime>) (json, typeOfT, context) ->
                                LocalDateTime.parse(json.getAsString(), DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                .create();
        // Gson leaves nulls out by default; this is the one setting needed to match it.
        Json77 json = Json77.builder().pretty().include(Inclusion.NON_NULL).build();

        Event event = new Event();
        event.name = "launch";
        event.at = LocalDateTime.of(2026, 12, 12, 10, 0, 0, 123_000_000);
        event.history = List.of(LocalDateTime.of(2026, 1, 1, 0, 0));

        String expected = gson.toJson(event);
        assertEquals(expected, json.write(event));

        Event back = json.read(expected, Event.class);
        assertEquals(event.at, back.at);
        assertEquals(event.history, back.history);
    }
}
