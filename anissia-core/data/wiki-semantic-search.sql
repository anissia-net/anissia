CREATE TABLE IF NOT EXISTS wiki_semantic_sync (
    anime_no BIGINT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    active_generation BIGINT NOT NULL DEFAULT 0,
    active_chunk_count INT NOT NULL DEFAULT 0,
    pending BOOLEAN NOT NULL DEFAULT TRUE,
    force_embedding BOOLEAN NOT NULL DEFAULT FALSE,
    attempts INT NOT NULL DEFAULT 0,
    next_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (anime_no),
    KEY wiki_semantic_pending (pending, next_at, anime_no)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS wiki_semantic_state (
    index_name VARCHAR(100) NOT NULL,
    enqueued_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    rebuild_revision BIGINT NOT NULL DEFAULT 0,
    finished_revision BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (index_name)
) ENGINE=InnoDB;
