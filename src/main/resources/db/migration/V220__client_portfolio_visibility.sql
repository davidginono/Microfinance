-- A null officer denotes an explicitly authorized branch-wide read.
CREATE FUNCTION portfolio_client_visible(institution text, branch text, client uuid, officer uuid)
RETURNS boolean LANGUAGE sql STABLE PARALLEL SAFE AS $$
    SELECT officer IS NULL OR officer = (
        SELECT a.officer_id FROM client_officer_assignment a
        WHERE a.sacco_id = institution AND a.station_id = branch AND a.client_id = client
        ORDER BY a.revision DESC LIMIT 1
    )
$$;
