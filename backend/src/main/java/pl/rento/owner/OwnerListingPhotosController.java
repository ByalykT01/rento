package pl.rento.owner;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@Profile({"local-owner", "private-staging"})
@RequestMapping("/api/owner/listings/{id}/photos")
class OwnerListingPhotosController {
    private final ListingPhotos photos;
    private final PhotoProcessor processor;

    OwnerListingPhotosController(ListingPhotos photos, PhotoProcessor processor) {
        this.photos = photos;
        this.processor = processor;
    }

    @GetMapping
    List<ListingPhotos.Photo> list(Principal owner, @PathVariable UUID id) {
        return photos.list(id, owner.getName());
    }

    @PutMapping(path = "/{photoId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<ListingPhotos.Photo> upload(Principal owner, @PathVariable UUID id, @PathVariable UUID photoId,
                                               @RequestPart("file") MultipartFile file) {
        photos.checkUploadPermission(id, owner.getName());
        var result = photos.save(id, photoId, owner.getName(), processor.process(file));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.photo());
    }

    @GetMapping("/{photoId}/preview")
    ResponseEntity<byte[]> preview(Principal owner, @PathVariable UUID id, @PathVariable UUID photoId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .body(photos.preview(id, photoId, owner.getName()));
    }

    @DeleteMapping("/{photoId}")
    ResponseEntity<Void> remove(Principal owner, @PathVariable UUID id, @PathVariable UUID photoId) {
        photos.remove(id, photoId, owner.getName());
        return ResponseEntity.noContent().build();
    }
}
