-- Incremental migration. Existing messages keep NULL request IDs and remain readable.
SET NAMES utf8mb4;
USE `PulseTalk`;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='message' AND column_name='client_message_id'),
 'SELECT 1', 'ALTER TABLE message
 ADD COLUMN client_message_id VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD COLUMN request_hash BINARY(32) NULL,
 ADD COLUMN recalled_at DATETIME(3) NULL,
 ADD COLUMN image_context_id BIGINT NULL,
 ADD UNIQUE KEY uk_message_client(sender_id,session_id,client_message_id),
 ADD KEY idx_message_page(session_id,created_time,message_id)');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;
SET @ddl = IF(EXISTS (SELECT 1 FROM information_schema.columns
 WHERE table_schema=DATABASE() AND table_name='session' AND column_name='last_event_seq'),
 'SELECT 1', 'ALTER TABLE `session` ADD COLUMN last_event_seq BIGINT NOT NULL DEFAULT 0');
PREPARE migration FROM @ddl;
EXECUTE migration;
DEALLOCATE PREPARE migration;

CREATE TABLE IF NOT EXISTS message_event (
    session_id BIGINT NOT NULL,
    seq BIGINT NOT NULL,
    message_id BIGINT NOT NULL,
    kind VARCHAR(20) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    published_at DATETIME(3) NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_retry_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (session_id,seq),
    UNIQUE KEY uk_message_event(message_id,kind),
    KEY idx_pending(published_at,next_retry_at),
    KEY idx_event_retention(created_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS message_search (
    message_id BIGINT NOT NULL PRIMARY KEY,
    session_id BIGINT NOT NULL,
    created_time DATETIME NOT NULL,
    type TINYINT NOT NULL,
    search_text TEXT NOT NULL,
    KEY idx_search_page(session_id,created_time,message_id),
    KEY idx_search_time(created_time,message_id),
    FULLTEXT KEY ft_body(search_text) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS message_favorite (
    user_id BIGINT NOT NULL,
    message_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id,message_id),
    KEY idx_fav_time(user_id,created_at,message_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS ai_run (
    question_message_id BIGINT NOT NULL PRIMARY KEY,
    session_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    image_message_id BIGINT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    attempt INT NOT NULL DEFAULT 1,
    lease_until DATETIME(3) NULL,
    answer_message_id BIGINT NULL,
    error_code VARCHAR(48) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_ai_queue(state,created_at),
    KEY idx_ai_session(session_id,state,created_at),
    UNIQUE KEY uk_ai_answer(answer_message_id)
) ENGINE=InnoDB;
