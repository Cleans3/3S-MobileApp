-- Catalog search (GET /api/titles?q=) on 100,000 titles: until now every search with text read the whole table (LIKE '%q%' on the
-- folded text of V13 has no index to use) and the first page with no search text sorted it all. Trigram indexes on the same folded
-- expressions the search filters by let LIKE '%q%' on each searched field use a GIN index; PostgreSQL ORs the four bitmaps.
-- pg_trgm is a trusted extension (PostgreSQL 13+): the database owner, who runs Flyway, may create it. The server's rows-only role
-- (AppDbRole) only calls its functions, which every role may execute.
create extension if not exists pg_trgm;

-- array_to_string is only STABLE, which an index expression may not use. For a text[] its result depends on no setting, so this
-- wrapper may be IMMUTABLE. The search reads authors and subjects through it, so its filter matches these index expressions.
create function shelftap_join(text[]) returns text
    language sql immutable parallel safe
    as $$ select array_to_string($1, ' ') $$;

create index title_title_trgm on title using gin (shelftap_fold(title) gin_trgm_ops);
create index title_isbn_trgm on title using gin (shelftap_fold(isbn) gin_trgm_ops);
create index title_authors_trgm on title using gin (shelftap_fold(shelftap_join(authors)) gin_trgm_ops);
create index title_subjects_trgm on title using gin (shelftap_fold(shelftap_join(subjects)) gin_trgm_ops);

-- The catalog's pages are ordered by title, then id.
create index title_order_ix on title (title, id);
