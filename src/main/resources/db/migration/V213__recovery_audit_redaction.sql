CREATE FUNCTION recovery_redact_credentials(value jsonb) RETURNS jsonb LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
    IF jsonb_typeof(value)='object' THEN
        RETURN coalesce((SELECT jsonb_object_agg(key,recovery_redact_credentials(v))
          FROM jsonb_each(value) AS fields(key,v)
          WHERE regexp_replace(lower(key),'[^a-z0-9]','','g') !~ '(password|credential|secret|apikey|token|codehash|otpcode)'), '{}'::jsonb);
    ELSIF jsonb_typeof(value)='array' THEN
        RETURN coalesce((SELECT jsonb_agg(recovery_redact_credentials(v) ORDER BY n)
          FROM jsonb_array_elements(value) WITH ORDINALITY AS fields(v,n)), '[]'::jsonb);
    END IF;
    RETURN value;
END $$;
