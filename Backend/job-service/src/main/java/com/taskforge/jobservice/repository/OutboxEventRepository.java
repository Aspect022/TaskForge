package com.taskforge.jobservice.repository;

import com.taskforge.jobservice.domain.OutboxEvent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

	/**
	 * Locks the next publishable events. The lock timeout of -2 is Hibernate's SKIP LOCKED, so several
	 * job-service instances can publish at once without sending the same row twice.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
	@Query("""
			select e from OutboxEvent e
			where e.publishedAt is null and (e.availableAt is null or e.availableAt <= :now)
			order by e.createdAt
			""")
	List<OutboxEvent> lockPublishable(Instant now, Limit limit);
}
