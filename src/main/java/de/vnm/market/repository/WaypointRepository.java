package de.vnm.market.repository;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOneModel;
import com.mongodb.client.model.ReplaceOptions;
import de.vnm.market.model.Position;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.bson.Document;
import org.springframework.stereotype.Repository;

/** The {@code waypoints} collection: where each waypoint is. Waypoints do not move; a reset empties it. */
@Repository
public class WaypointRepository {

    private static final String COLLECTION = "waypoints";

    private final MongoDatabase database;

    public WaypointRepository(MongoDatabase database) {
        this.database = database;
    }

    public Set<String> known() {
        return waypoints().find().into(new ArrayList<>()).stream()
                .map(document -> document.getString("_id"))
                .collect(Collectors.toSet());
    }

    /** Callers write inside {@link UniverseStateRepository#unlessReset}. */
    public void save(String systemSymbol, List<Position> positions) {
        if (positions.isEmpty()) {
            return;
        }
        waypoints().bulkWrite(positions.stream()
                .map(position -> new ReplaceOneModel<>(Filters.eq(position.symbol()),
                        new Document("_id", position.symbol()).append("system", systemSymbol)
                                .append("x", position.x()).append("y", position.y()),
                        new ReplaceOptions().upsert(true)))
                .toList());
    }

    /** The waypoints of one system, by symbol. */
    public Map<String, Position> inSystem(String systemSymbol) {
        Map<String, Position> found = new HashMap<>();
        for (Document document : waypoints().find(Filters.eq("system", systemSymbol))) {
            found.put(document.getString("_id"), position(document));
        }
        return found;
    }

    private static Position position(Document document) {
        return new Position(document.getString("_id"), document.getInteger("x"), document.getInteger("y"));
    }

    private MongoCollection<Document> waypoints() {
        return database.getCollection(COLLECTION);
    }
}
