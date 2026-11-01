package sn.fidju.fleet;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Dépôt interne des entretiens réalisés. La liste filtrée et paginée ({@code listMaintenanceRecords}) est dans
 * {@link MaintenanceRecordQueries}.
 */
interface MaintenanceRecordRepository extends JpaRepository<MaintenanceRecordEntity, UUID> {}
