package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Component
final class LocalReading {
    private final JsonNode articles;
    LocalReading(ObjectMapper mapper,@Value("${LOCAL_READING_FILE:../../produce/data/working/reading/articles.json}") String file) throws IOException {
        Path p=Path.of(file); articles=Files.isRegularFile(p)?mapper.readTree(p.toFile()):mapper.createObjectNode();
    }
    String url(Object seed) {
        if(seed==null)return null;
        JsonNode item=articles.path(seed.toString());
        return item.path("body").asText().isBlank()?null:item.path("url").asText(null);
    }
    JsonNode forEvent(Object seed,JsonNode doc) {
        String url=url(seed);
        if(url==null)return null;
        JsonNode item=articles.path(seed.toString());
        for(JsonNode source:doc.path("sources")) if(url.equals(source.path("url").asText())) {
            ObjectNode result=item.deepCopy();
            result.put("source",item.path("source").asText(source.path("name").asText()));
            return result;
        }
        return null;
    }
}
