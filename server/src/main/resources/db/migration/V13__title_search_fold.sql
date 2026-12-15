-- Case- and diacritic-folded text for online catalog search (incl. Vietnamese đ/Đ), using built-in NFD without extensions.
create or replace function shelftap_fold(text) returns text
    language sql immutable strict as $$
    select lower(regexp_replace(
        normalize(replace(replace($1, 'đ', 'd'), 'Đ', 'D'), NFD),
        '[' || chr(x'0300'::int) || '-' || chr(x'036f'::int) || ']', '', 'g'
    ));
$$;
