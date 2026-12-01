-- V70 and V70.1 shape synthetic movements with the posting table's composite
-- type. Preserve their exact columns so V71 can extend the table on PostgreSQL 16.
DO $$
DECLARE
    columns text;
    movement_view regclass;
    definition text;
    original_cast text := format('NULL::%s,', 'accountant_loan_post'::regclass);
BEGIN
    SELECT string_agg(format('%I %s', attname, format_type(atttypid, atttypmod)), ', ' ORDER BY attnum)
      INTO columns
      FROM pg_attribute
     WHERE attrelid = 'accountant_loan_post'::regclass AND attnum > 0 AND NOT attisdropped;
    EXECUTE format('CREATE TYPE accountant_loan_post_v70_row AS (%s)', columns);

    FOREACH movement_view IN ARRAY ARRAY['accountant_loan_movement_base'::regclass, 'accountant_loan_movement'::regclass]
    LOOP
        definition := pg_get_viewdef(movement_view);
        IF strpos(definition, original_cast) = 0 THEN
            RAISE EXCEPTION 'Expected the V70 posting row type in %', movement_view;
        END IF;
        EXECUTE format('CREATE OR REPLACE VIEW %s AS %s', movement_view,
                       replace(definition, original_cast, 'NULL::accountant_loan_post_v70_row,'));
    END LOOP;
END $$;
