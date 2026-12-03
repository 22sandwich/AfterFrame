CREATE TABLE openai_request_usage (
    user_id bigint PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    usage_day date NOT NULL,
    request_count integer NOT NULL CHECK (request_count > 0)
);
