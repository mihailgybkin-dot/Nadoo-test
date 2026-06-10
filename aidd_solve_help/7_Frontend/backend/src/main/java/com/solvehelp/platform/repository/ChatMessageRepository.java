package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {
    List<ChatMessage> findByChatIdOrderBySentAtAsc(UUID chatId);

    List<ChatMessage> findByChatIdAndSentAtAfterOrderBySentAtAsc(UUID chatId, Instant after);

    @Modifying
    void deleteByChatId(UUID chatId);
}
