package pl.rento.discovery;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class OverviewController {
    private static final String VECTOR_TILE = "application/vnd.mapbox-vector-tile";
    private final OverviewTiles tiles;

    OverviewController(OverviewTiles tiles) {
        this.tiles = tiles;
    }

    @GetMapping(path = "/api/overview/{z}/{x}/{y}.mvt", produces = VECTOR_TILE)
    ResponseEntity<byte[]> tile(@PathVariable int z, @PathVariable int x, @PathVariable int y) {
        if (z < 6 || z > 14 || x < 0 || y < 0 || x >= (1 << z) || y >= (1 << z)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid overview tile coordinates");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tiles.read(z, x, y));
    }
}
