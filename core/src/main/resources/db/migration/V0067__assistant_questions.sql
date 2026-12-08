-- "Hỏi AI": what customers ask the assistant, so administrators see what it is used for, and the answers they saved for questions
-- that come up often. Written only by core (engagement.assistant). No customer id is kept: the questions are counted, not traced.
create schema if not exists assistant;

create table assistant.questions (
    id           bigint generated always as identity primary key,
    asked_at     timestamptz  not null default now(),
    question     varchar(500) not null,                  -- as typed, trimmed
    question_key varchar(200) not null,                  -- folded (lower case, no accents or punctuation): the same question twice
    intent       varchar(10)  not null check (intent in ('GREETING', 'THANKS', 'GOODBYE', 'ABOUT', 'HISTORY', 'MY_ORDER', 'SHOP_INFO',
                                                          'APP_HELP', 'DISH', 'OTHER')),
    source       varchar(8)   not null check (source in ('SAVED', 'RULE', 'CACHE', 'MODEL', 'FALLBACK')),
    latency_ms   integer      not null check (latency_ms >= 0),
    dish_count   smallint     not null default 0 check (dish_count >= 0)
);
create index questions_asked_at_idx on assistant.questions (asked_at desc);

create table assistant.saved_answers (
    id           uuid primary key,
    question_key varchar(200)  not null unique,
    question     varchar(500)  not null,
    answer       varchar(1000) not null,
    updated_by   uuid          not null,
    updated_at   timestamptz   not null
);
