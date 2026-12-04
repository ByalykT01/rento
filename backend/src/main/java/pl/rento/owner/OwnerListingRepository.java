package pl.rento.owner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;

interface OwnerListingRepository extends JpaRepository<OwnerListing, UUID> {
    boolean existsByIdAndOwnerUsername(UUID id, String ownerUsername);

    @EntityGraph(attributePaths = "unit")
    List<OwnerListing> findAllByOwnerUsernameOrderByTitleAscIdAsc(String ownerUsername);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<OwnerListing> findByIdAndOwnerUsername(UUID id, String ownerUsername);
}
