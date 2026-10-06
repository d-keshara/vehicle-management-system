package com.lankaautocare.api.repository;

import com.lankaautocare.api.entity.ComplaintSuggestion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ComplaintSuggestionRepository extends JpaRepository<ComplaintSuggestion, Long> {

    Optional<ComplaintSuggestion> findByTicketId(Long ticketId);

    List<ComplaintSuggestion> findByTicketIdIn(Collection<Long> ticketIds);

    void deleteByTicketId(Long ticketId);
}
