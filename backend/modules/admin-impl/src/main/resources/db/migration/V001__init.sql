-- =============================================================================
-- V001: Baseline schema for Yipada
-- =============================================================================
-- Squashed from the pre-release migration history. Generated with
-- `pg_dump --schema-only` from a fully migrated database, then cleaned.
-- =============================================================================

--
-- Name: notify_api_key_change(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.notify_api_key_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        -- Ignore last_used_at-only updates from evaluation traffic.
        IF OLD.token_hash = NEW.token_hash AND
           OLD.token_prefix = NEW.token_prefix AND
           OLD.environment_id = NEW.environment_id AND
           OLD.is_primary = NEW.is_primary AND
           OLD.valid_until IS NOT DISTINCT FROM NEW.valid_until THEN
            RETURN NEW;
        END IF;

        PERFORM pg_notify('flag_change', json_build_object(
            'environmentId', NEW.environment_id,
            'eventType', 'api-key-rotated',
            'validUntil', NEW.valid_until
        )::text);
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN
        PERFORM pg_notify('flag_change', json_build_object(
            'environmentId', OLD.environment_id,
            'eventType', 'api-key-rotated',
            'validUntil', NULL
        )::text);
        RETURN OLD;
    END IF;

    RETURN NEW;
END;
$$;


--
-- Name: notify_flag_change(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.notify_flag_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    env_id INTEGER;
    v_project_id INTEGER;
    seg_id INTEGER;
    feature_flag_id INTEGER;
    flag_key TEXT;
    payload JSON;
    env_record RECORD;
BEGIN
    CASE TG_TABLE_NAME
        WHEN 'flag_values' THEN
            env_id := COALESCE(NEW.environment_id, OLD.environment_id);
            feature_flag_id := COALESCE(NEW.feature_flag_id, OLD.feature_flag_id);

            IF feature_flag_id IS NOT NULL THEN
                SELECT ff.key INTO flag_key
                FROM feature_flags ff
                WHERE ff.id = feature_flag_id;
            END IF;

            IF env_id IS NOT NULL THEN
                payload := json_build_object(
                    'environmentId', env_id,
                    'eventType', 'flag-updated',
                    'flagKey', COALESCE(flag_key, 'unknown')
                );
                PERFORM pg_notify('flag_change', payload::text);
            END IF;

        WHEN 'segment_rules' THEN
            seg_id := COALESCE(NEW.segment_id, OLD.segment_id);
            FOR env_record IN
                SELECT DISTINCT fv.environment_id
                FROM flag_match_rules fmr
                JOIN flag_values fv ON fv.id = fmr.flag_value_id
                WHERE fmr.segment_id = seg_id
            LOOP
                payload := json_build_object(
                    'environmentId', env_record.environment_id,
                    'eventType', 'config-updated',
                    'reason', 'segment-modified'
                );
                PERFORM pg_notify('flag_change', payload::text);
            END LOOP;

        WHEN 'feature_flags' THEN
            v_project_id := COALESCE(NEW.project_id, OLD.project_id);
            FOR env_record IN
                SELECT e.id AS environment_id
                FROM environments e
                WHERE e.project_id = v_project_id
            LOOP
                payload := json_build_object(
                    'environmentId', env_record.environment_id,
                    'eventType', 'config-updated',
                    'reason', 'feature-flag-modified'
                );
                PERFORM pg_notify('flag_change', payload::text);
            END LOOP;
    END CASE;

    RETURN COALESCE(NEW, OLD);
END;
$$;


--
-- Name: notify_permission_change(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION public.notify_permission_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM pg_notify('permission_change', TG_TABLE_NAME);
    RETURN COALESCE(NEW, OLD);
END;
$$;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: actions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.actions (
    name character varying NOT NULL
);


--
-- Name: api_keys; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.api_keys (
    id integer NOT NULL,
    environment_id integer NOT NULL,
    token_prefix character varying(12) NOT NULL,
    last_used_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    is_primary boolean DEFAULT true NOT NULL,
    valid_until timestamp with time zone,
    token_hash text CONSTRAINT api_keys_token_hash_not_null1 NOT NULL,
    token_encrypted text
);


--
-- Name: api_keys_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.api_keys_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: api_keys_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.api_keys_id_seq OWNED BY public.api_keys.id;


--
-- Name: audit_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.audit_log (
    id integer NOT NULL,
    "timestamp" timestamp with time zone NOT NULL,
    user_id integer,
    action character varying NOT NULL,
    entity_type character varying NOT NULL,
    entity_id integer NOT NULL,
    project_id integer,
    organization_id integer,
    before_value jsonb,
    after_value jsonb
);


--
-- Name: audit_log_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.audit_log_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: audit_log_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.audit_log_id_seq OWNED BY public.audit_log.id;


--
-- Name: device_codes; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.device_codes (
    id integer NOT NULL,
    device_code character varying(64) NOT NULL,
    user_code character varying(16) NOT NULL,
    user_id integer,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    authorized_at timestamp with time zone,
    polled_at timestamp with time zone
);


--
-- Name: device_codes_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.device_codes_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: device_codes_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.device_codes_id_seq OWNED BY public.device_codes.id;


--
-- Name: email_confirmation_tokens; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.email_confirmation_tokens (
    id integer NOT NULL,
    user_id integer NOT NULL,
    email character varying(255) NOT NULL,
    token character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    confirmed_at timestamp with time zone
);


--
-- Name: email_confirmation_tokens_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.email_confirmation_tokens_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: email_confirmation_tokens_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.email_confirmation_tokens_id_seq OWNED BY public.email_confirmation_tokens.id;


--
-- Name: environments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.environments (
    id integer NOT NULL,
    project_id integer NOT NULL,
    name character varying NOT NULL,
    description character varying,
    color character varying DEFAULT '#6B7280'::character varying NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: environments_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.environments_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: environments_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.environments_id_seq OWNED BY public.environments.id;


--
-- Name: event_deliveries; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_deliveries (
    id bigint NOT NULL,
    delivery_id character varying(36) NOT NULL,
    event_outbox_id bigint NOT NULL,
    event_id character varying(36) NOT NULL,
    destination_id integer NOT NULL,
    status character varying(40) DEFAULT 'pending'::character varying NOT NULL,
    attempt_count integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    lease_owner character varying(100),
    lease_expires_at timestamp with time zone,
    last_attempt_at timestamp with time zone,
    last_http_status integer,
    last_error text,
    response_body_preview text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT event_deliveries_status_check CHECK (((status)::text = ANY ((ARRAY['pending'::character varying, 'in_progress'::character varying, 'retry_scheduled'::character varying, 'succeeded'::character varying, 'failed_permanent'::character varying, 'dead_letter'::character varying, 'skipped'::character varying])::text[])))
);


--
-- Name: event_deliveries_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.event_deliveries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: event_deliveries_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.event_deliveries_id_seq OWNED BY public.event_deliveries.id;


--
-- Name: event_delivery_attempts; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_delivery_attempts (
    id bigint NOT NULL,
    delivery_id bigint NOT NULL,
    attempt_no integer NOT NULL,
    started_at timestamp with time zone NOT NULL,
    finished_at timestamp with time zone,
    duration_ms integer,
    request_headers jsonb,
    request_body_sha256 character varying(64),
    response_status integer,
    response_headers jsonb,
    error_class character varying(100),
    error_message text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: event_delivery_attempts_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.event_delivery_attempts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: event_delivery_attempts_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.event_delivery_attempts_id_seq OWNED BY public.event_delivery_attempts.id;


--
-- Name: event_destination_subscriptions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_destination_subscriptions (
    destination_id integer NOT NULL,
    event_type character varying(200) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: event_destinations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_destinations (
    id integer NOT NULL,
    org_id integer NOT NULL,
    project_id integer NOT NULL,
    environment_id integer,
    destination_type character varying(50) NOT NULL,
    name character varying(200) NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    disabled_by_system boolean DEFAULT false NOT NULL,
    disabled_reason text,
    disabled_at timestamp with time zone,
    old_secret_valid_until timestamp with time zone,
    timeout_ms integer DEFAULT 5000 NOT NULL,
    max_attempts integer,
    consecutive_failures integer DEFAULT 0 NOT NULL,
    consecutive_terminal_failures integer DEFAULT 0 NOT NULL,
    last_success_at timestamp with time zone,
    last_failure_at timestamp with time zone,
    created_by integer,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    secret_current_encrypted text,
    secret_previous_encrypted text,
    config_encrypted text,
    CONSTRAINT event_destinations_max_attempts_check CHECK (((max_attempts IS NULL) OR (max_attempts > 0))),
    CONSTRAINT event_destinations_timeout_check CHECK ((timeout_ms > 0)),
    CONSTRAINT event_destinations_type_check CHECK (((destination_type)::text = ANY ((ARRAY['webhook_http'::character varying, 'slack_incoming_webhook'::character varying, 'slack_bot'::character varying])::text[])))
);


--
-- Name: event_destinations_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.event_destinations_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: event_destinations_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.event_destinations_id_seq OWNED BY public.event_destinations.id;


--
-- Name: event_outbox; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_outbox (
    id bigint NOT NULL,
    event_id character varying(36) NOT NULL,
    org_id integer NOT NULL,
    project_id integer NOT NULL,
    environment_id integer,
    event_type character varying(200) NOT NULL,
    event_version integer DEFAULT 1 NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    emitted_at timestamp with time zone DEFAULT now() NOT NULL,
    actor_type character varying(100),
    actor_id integer,
    resource_type character varying(100),
    resource_id integer,
    trace_id character varying(100),
    payload jsonb NOT NULL,
    payload_schema_version integer DEFAULT 1 NOT NULL,
    status character varying(40) DEFAULT 'pending_fanout'::character varying NOT NULL,
    fanout_attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone,
    last_error text,
    lease_owner character varying(100),
    lease_expires_at timestamp with time zone,
    CONSTRAINT event_outbox_status_check CHECK (((status)::text = ANY ((ARRAY['pending_fanout'::character varying, 'fanout_in_progress'::character varying, 'fanned_out'::character varying, 'fanout_failed'::character varying])::text[])))
);


--
-- Name: event_outbox_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.event_outbox_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: event_outbox_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.event_outbox_id_seq OWNED BY public.event_outbox.id;


--
-- Name: feature_flags; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.feature_flags (
    id integer NOT NULL,
    project_id integer NOT NULL,
    key character varying NOT NULL,
    name character varying NOT NULL,
    description character varying,
    flag_value_type character varying NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    deleted_at timestamp with time zone,
    deleted_by integer
);


--
-- Name: feature_flags_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.feature_flags_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: feature_flags_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.feature_flags_id_seq OWNED BY public.feature_flags.id;


--
-- Name: flag_match_rules; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_match_rules (
    id integer NOT NULL,
    flag_value_id integer NOT NULL,
    segment_id integer,
    flag_value character varying NOT NULL,
    order_index integer DEFAULT 0 NOT NULL
);


--
-- Name: flag_match_rules_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.flag_match_rules_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: flag_match_rules_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.flag_match_rules_id_seq OWNED BY public.flag_match_rules.id;


--
-- Name: flag_rule_conditions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_rule_conditions (
    id integer NOT NULL,
    flag_rule_id integer NOT NULL,
    match_type character varying NOT NULL,
    key character varying NOT NULL,
    value character varying NOT NULL,
    order_index integer DEFAULT 0 NOT NULL
);


--
-- Name: flag_rule_conditions_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.flag_rule_conditions_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: flag_rule_conditions_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.flag_rule_conditions_id_seq OWNED BY public.flag_rule_conditions.id;


--
-- Name: flag_rules_versions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_rules_versions (
    id integer NOT NULL,
    feature_flag_id integer NOT NULL,
    environment_id integer NOT NULL,
    version integer NOT NULL,
    snapshot jsonb NOT NULL,
    user_id integer,
    created_at timestamp with time zone NOT NULL
);


--
-- Name: flag_rules_versions_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.flag_rules_versions_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: flag_rules_versions_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.flag_rules_versions_id_seq OWNED BY public.flag_rules_versions.id;


--
-- Name: flag_value_types; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_value_types (
    name character varying NOT NULL
);


--
-- Name: flag_values; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_values (
    id integer NOT NULL,
    feature_flag_id integer NOT NULL,
    environment_id integer NOT NULL,
    default_value character varying NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    variants_attribute character varying DEFAULT 'user_id'::character varying,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: flag_values_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.flag_values_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: flag_values_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.flag_values_id_seq OWNED BY public.flag_values.id;


--
-- Name: flag_variants; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flag_variants (
    id integer NOT NULL,
    flag_value_id integer NOT NULL,
    name character varying(255) NOT NULL,
    value character varying(1000) NOT NULL,
    percentage integer NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT flag_variants_percentage_check CHECK (((percentage >= 0) AND (percentage <= 100)))
);


--
-- Name: flag_variants_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.flag_variants_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: flag_variants_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.flag_variants_id_seq OWNED BY public.flag_variants.id;


--
-- Name: group_members; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.group_members (
    group_id integer NOT NULL,
    user_id integer NOT NULL,
    created_at timestamp with time zone NOT NULL
);


--
-- Name: group_permissions; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.group_permissions (
    id integer NOT NULL,
    group_id integer NOT NULL,
    action character varying NOT NULL,
    project_id integer,
    environment_id integer,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT group_permission_scope_hierarchy CHECK (((environment_id IS NULL) OR (project_id IS NOT NULL)))
);


--
-- Name: group_permissions_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.group_permissions_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: group_permissions_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.group_permissions_id_seq OWNED BY public.group_permissions.id;


--
-- Name: groups; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.groups (
    id integer NOT NULL,
    organization_id integer NOT NULL,
    name character varying(100) NOT NULL,
    description character varying(500),
    is_protected boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: groups_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.groups_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: groups_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.groups_id_seq OWNED BY public.groups.id;


--
-- Name: invitation_groups; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.invitation_groups (
    invitation_id integer NOT NULL,
    group_id integer NOT NULL
);


--
-- Name: match_types; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.match_types (
    name character varying NOT NULL
);


--
-- Name: observed_context_keys; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.observed_context_keys (
    id integer NOT NULL,
    project_id integer NOT NULL,
    key character varying(255) NOT NULL,
    last_seen_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: observed_context_keys_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.observed_context_keys_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: observed_context_keys_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.observed_context_keys_id_seq OWNED BY public.observed_context_keys.id;


--
-- Name: org_members; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.org_members (
    organization_id integer NOT NULL,
    user_id integer NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: organization_invitations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.organization_invitations (
    id integer NOT NULL,
    organization_id integer NOT NULL,
    email character varying(255) NOT NULL,
    token character varying(64) NOT NULL,
    invited_by integer NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    accepted_at timestamp with time zone,
    accepted_by integer,
    CONSTRAINT organization_invitations_email_valid CHECK ((((email)::text = lower((email)::text)) AND ((email)::text = btrim((email)::text)) AND ((email)::text ~ '^[^@[:space:]]+@[^@[:space:]]+[.][^@[:space:]]+$'::text)))
);


--
-- Name: organization_invitations_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.organization_invitations_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: organization_invitations_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.organization_invitations_id_seq OWNED BY public.organization_invitations.id;


--
-- Name: organizations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.organizations (
    id integer NOT NULL,
    name character varying NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: organizations_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.organizations_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: organizations_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.organizations_id_seq OWNED BY public.organizations.id;


--
-- Name: password_reset_tokens; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.password_reset_tokens (
    id integer NOT NULL,
    user_id integer NOT NULL,
    token character varying(64) NOT NULL,
    created_by integer NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone
);


--
-- Name: password_reset_tokens_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.password_reset_tokens_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: password_reset_tokens_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.password_reset_tokens_id_seq OWNED BY public.password_reset_tokens.id;


--
-- Name: projects; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.projects (
    id integer NOT NULL,
    organization_id integer NOT NULL,
    name character varying NOT NULL,
    color character varying(7) NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    flag_key_style character varying DEFAULT 'Kebab'::character varying NOT NULL
);


--
-- Name: projects_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.projects_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: projects_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.projects_id_seq OWNED BY public.projects.id;


--
-- Name: refresh_tokens; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.refresh_tokens (
    id integer NOT NULL,
    user_id integer NOT NULL,
    token_hash character varying(64) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    revoked_at timestamp with time zone
);


--
-- Name: refresh_tokens_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.refresh_tokens_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: refresh_tokens_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.refresh_tokens_id_seq OWNED BY public.refresh_tokens.id;


--
-- Name: sdk_sse_connections; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sdk_sse_connections (
    id integer CONSTRAINT sdk_active_sse_connections_id_not_null NOT NULL,
    environment_id integer CONSTRAINT sdk_active_sse_connections_environment_id_not_null NOT NULL,
    api_key_prefix character varying(12) CONSTRAINT sdk_active_sse_connections_api_key_prefix_not_null NOT NULL,
    sdk_name character varying(50),
    sdk_version character varying(50),
    connected_at timestamp with time zone DEFAULT now() CONSTRAINT sdk_active_sse_connections_connected_at_not_null NOT NULL,
    last_accumulated_at timestamp with time zone DEFAULT now() CONSTRAINT sdk_active_sse_connections_last_accumulated_at_not_null NOT NULL,
    disconnected_at timestamp with time zone,
    ip_address character varying(45)
);


--
-- Name: sdk_active_sse_connections_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.sdk_active_sse_connections_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: sdk_active_sse_connections_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.sdk_active_sse_connections_id_seq OWNED BY public.sdk_sse_connections.id;


--
-- Name: sdk_telemetry; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sdk_telemetry (
    project_id integer NOT NULL,
    sdk_name character varying(100) NOT NULL,
    sdk_version character varying(50) NOT NULL,
    client_type character varying(20) NOT NULL,
    runtime_version character varying(100),
    os character varying(50),
    arch character varying(20),
    features jsonb,
    request_count bigint DEFAULT 1 NOT NULL,
    first_seen_at timestamp with time zone DEFAULT now() NOT NULL,
    last_seen_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: sdk_usage_metrics; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sdk_usage_metrics (
    organization_id integer NOT NULL,
    project_id integer NOT NULL,
    environment_id integer NOT NULL,
    bucket_start timestamp with time zone NOT NULL,
    request_count bigint DEFAULT 0 NOT NULL,
    single_flag_requests bigint DEFAULT 0 NOT NULL,
    bulk_flag_requests bigint DEFAULT 0 NOT NULL,
    completed_sse_sessions integer DEFAULT 0 CONSTRAINT sdk_usage_metrics_sse_connections_not_null NOT NULL,
    sse_connection_seconds bigint DEFAULT 0 NOT NULL,
    sse_events_sent bigint DEFAULT 0 NOT NULL,
    sse_heartbeats_sent bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: segment_rules; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.segment_rules (
    id integer NOT NULL,
    segment_id integer NOT NULL,
    rule_index integer DEFAULT 0 NOT NULL,
    match_type character varying NOT NULL,
    key character varying NOT NULL,
    value character varying NOT NULL
);


--
-- Name: segment_rules_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.segment_rules_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: segment_rules_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.segment_rules_id_seq OWNED BY public.segment_rules.id;


--
-- Name: segments; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.segments (
    id integer NOT NULL,
    project_id integer NOT NULL,
    name character varying NOT NULL,
    description character varying,
    created_at timestamp without time zone NOT NULL,
    updated_at timestamp without time zone NOT NULL
);


--
-- Name: segments_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.segments_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: segments_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.segments_id_seq OWNED BY public.segments.id;


--
-- Name: session_invalidations; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.session_invalidations (
    user_id integer NOT NULL,
    invalid_before timestamp with time zone NOT NULL
);


--
-- Name: system_admins; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.system_admins (
    user_id integer NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: user_preferences; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.user_preferences (
    user_id integer NOT NULL,
    theme character varying(10) DEFAULT 'dark'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT user_preferences_theme_check CHECK (((theme)::text = ANY ((ARRAY['light'::character varying, 'dark'::character varying])::text[])))
);


--
-- Name: users; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.users (
    id integer NOT NULL,
    email character varying NOT NULL,
    password_hash character varying,
    first_name character varying NOT NULL,
    last_name character varying NOT NULL,
    external_id character varying(36),
    auth_method character varying(20) DEFAULT 'oidc'::character varying NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    email_verified boolean DEFAULT false NOT NULL,
    last_login_at timestamp with time zone,
    CONSTRAINT users_email_valid CHECK ((((email)::text = lower((email)::text)) AND ((email)::text = btrim((email)::text)) AND ((email)::text ~ '^[^@[:space:]]+@[^@[:space:]]+[.][^@[:space:]]+$'::text))),
    CONSTRAINT users_password_check CHECK ((((auth_method)::text <> 'password'::text) OR (password_hash IS NOT NULL)))
);


--
-- Name: users_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

CREATE SEQUENCE public.users_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: users_id_seq; Type: SEQUENCE OWNED BY; Schema: public; Owner: -
--

ALTER SEQUENCE public.users_id_seq OWNED BY public.users.id;


--
-- Name: api_keys id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_keys ALTER COLUMN id SET DEFAULT nextval('public.api_keys_id_seq'::regclass);


--
-- Name: audit_log id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log ALTER COLUMN id SET DEFAULT nextval('public.audit_log_id_seq'::regclass);


--
-- Name: device_codes id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_codes ALTER COLUMN id SET DEFAULT nextval('public.device_codes_id_seq'::regclass);


--
-- Name: email_confirmation_tokens id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.email_confirmation_tokens ALTER COLUMN id SET DEFAULT nextval('public.email_confirmation_tokens_id_seq'::regclass);


--
-- Name: environments id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.environments ALTER COLUMN id SET DEFAULT nextval('public.environments_id_seq'::regclass);


--
-- Name: event_deliveries id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries ALTER COLUMN id SET DEFAULT nextval('public.event_deliveries_id_seq'::regclass);


--
-- Name: event_delivery_attempts id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_delivery_attempts ALTER COLUMN id SET DEFAULT nextval('public.event_delivery_attempts_id_seq'::regclass);


--
-- Name: event_destinations id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations ALTER COLUMN id SET DEFAULT nextval('public.event_destinations_id_seq'::regclass);


--
-- Name: event_outbox id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox ALTER COLUMN id SET DEFAULT nextval('public.event_outbox_id_seq'::regclass);


--
-- Name: feature_flags id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.feature_flags ALTER COLUMN id SET DEFAULT nextval('public.feature_flags_id_seq'::regclass);


--
-- Name: flag_match_rules id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_match_rules ALTER COLUMN id SET DEFAULT nextval('public.flag_match_rules_id_seq'::regclass);


--
-- Name: flag_rule_conditions id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rule_conditions ALTER COLUMN id SET DEFAULT nextval('public.flag_rule_conditions_id_seq'::regclass);


--
-- Name: flag_rules_versions id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions ALTER COLUMN id SET DEFAULT nextval('public.flag_rules_versions_id_seq'::regclass);


--
-- Name: flag_values id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_values ALTER COLUMN id SET DEFAULT nextval('public.flag_values_id_seq'::regclass);


--
-- Name: flag_variants id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_variants ALTER COLUMN id SET DEFAULT nextval('public.flag_variants_id_seq'::regclass);


--
-- Name: group_permissions id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions ALTER COLUMN id SET DEFAULT nextval('public.group_permissions_id_seq'::regclass);


--
-- Name: groups id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.groups ALTER COLUMN id SET DEFAULT nextval('public.groups_id_seq'::regclass);


--
-- Name: observed_context_keys id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.observed_context_keys ALTER COLUMN id SET DEFAULT nextval('public.observed_context_keys_id_seq'::regclass);


--
-- Name: organization_invitations id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations ALTER COLUMN id SET DEFAULT nextval('public.organization_invitations_id_seq'::regclass);


--
-- Name: organizations id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organizations ALTER COLUMN id SET DEFAULT nextval('public.organizations_id_seq'::regclass);


--
-- Name: password_reset_tokens id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens ALTER COLUMN id SET DEFAULT nextval('public.password_reset_tokens_id_seq'::regclass);


--
-- Name: projects id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.projects ALTER COLUMN id SET DEFAULT nextval('public.projects_id_seq'::regclass);


--
-- Name: refresh_tokens id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.refresh_tokens ALTER COLUMN id SET DEFAULT nextval('public.refresh_tokens_id_seq'::regclass);


--
-- Name: sdk_sse_connections id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_sse_connections ALTER COLUMN id SET DEFAULT nextval('public.sdk_active_sse_connections_id_seq'::regclass);


--
-- Name: segment_rules id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segment_rules ALTER COLUMN id SET DEFAULT nextval('public.segment_rules_id_seq'::regclass);


--
-- Name: segments id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segments ALTER COLUMN id SET DEFAULT nextval('public.segments_id_seq'::regclass);


--
-- Name: users id; Type: DEFAULT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users ALTER COLUMN id SET DEFAULT nextval('public.users_id_seq'::regclass);


--
-- Name: actions actions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.actions
    ADD CONSTRAINT actions_pkey PRIMARY KEY (name);


--
-- Name: api_keys api_keys_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_keys
    ADD CONSTRAINT api_keys_pkey PRIMARY KEY (id);


--
-- Name: audit_log audit_log_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (id);


--
-- Name: device_codes device_codes_device_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_codes
    ADD CONSTRAINT device_codes_device_code_key UNIQUE (device_code);


--
-- Name: device_codes device_codes_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_codes
    ADD CONSTRAINT device_codes_pkey PRIMARY KEY (id);


--
-- Name: device_codes device_codes_user_code_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_codes
    ADD CONSTRAINT device_codes_user_code_key UNIQUE (user_code);


--
-- Name: email_confirmation_tokens email_confirmation_tokens_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.email_confirmation_tokens
    ADD CONSTRAINT email_confirmation_tokens_pkey PRIMARY KEY (id);


--
-- Name: email_confirmation_tokens email_confirmation_tokens_token_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.email_confirmation_tokens
    ADD CONSTRAINT email_confirmation_tokens_token_key UNIQUE (token);


--
-- Name: environments environments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.environments
    ADD CONSTRAINT environments_pkey PRIMARY KEY (id);


--
-- Name: environments environments_project_id_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.environments
    ADD CONSTRAINT environments_project_id_name_key UNIQUE (project_id, name);


--
-- Name: event_deliveries event_deliveries_delivery_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries
    ADD CONSTRAINT event_deliveries_delivery_id_key UNIQUE (delivery_id);


--
-- Name: event_deliveries event_deliveries_event_outbox_id_destination_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries
    ADD CONSTRAINT event_deliveries_event_outbox_id_destination_id_key UNIQUE (event_outbox_id, destination_id);


--
-- Name: event_deliveries event_deliveries_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries
    ADD CONSTRAINT event_deliveries_pkey PRIMARY KEY (id);


--
-- Name: event_delivery_attempts event_delivery_attempts_delivery_id_attempt_no_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_delivery_attempts
    ADD CONSTRAINT event_delivery_attempts_delivery_id_attempt_no_key UNIQUE (delivery_id, attempt_no);


--
-- Name: event_delivery_attempts event_delivery_attempts_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_delivery_attempts
    ADD CONSTRAINT event_delivery_attempts_pkey PRIMARY KEY (id);


--
-- Name: event_destination_subscriptions event_destination_subscriptions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destination_subscriptions
    ADD CONSTRAINT event_destination_subscriptions_pkey PRIMARY KEY (destination_id, event_type);


--
-- Name: event_destinations event_destinations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations
    ADD CONSTRAINT event_destinations_pkey PRIMARY KEY (id);


--
-- Name: event_outbox event_outbox_event_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox
    ADD CONSTRAINT event_outbox_event_id_key UNIQUE (event_id);


--
-- Name: event_outbox event_outbox_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox
    ADD CONSTRAINT event_outbox_pkey PRIMARY KEY (id);


--
-- Name: feature_flags feature_flags_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.feature_flags
    ADD CONSTRAINT feature_flags_pkey PRIMARY KEY (id);


--
-- Name: flag_match_rules flag_match_rules_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_match_rules
    ADD CONSTRAINT flag_match_rules_pkey PRIMARY KEY (id);


--
-- Name: flag_rule_conditions flag_rule_conditions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rule_conditions
    ADD CONSTRAINT flag_rule_conditions_pkey PRIMARY KEY (id);


--
-- Name: flag_rules_versions flag_rules_versions_feature_flag_id_environment_id_version_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions
    ADD CONSTRAINT flag_rules_versions_feature_flag_id_environment_id_version_key UNIQUE (feature_flag_id, environment_id, version);


--
-- Name: flag_rules_versions flag_rules_versions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions
    ADD CONSTRAINT flag_rules_versions_pkey PRIMARY KEY (id);


--
-- Name: flag_value_types flag_value_types_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_value_types
    ADD CONSTRAINT flag_value_types_pkey PRIMARY KEY (name);


--
-- Name: flag_values flag_values_feature_flag_id_environment_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_values
    ADD CONSTRAINT flag_values_feature_flag_id_environment_id_key UNIQUE (feature_flag_id, environment_id);


--
-- Name: flag_values flag_values_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_values
    ADD CONSTRAINT flag_values_pkey PRIMARY KEY (id);


--
-- Name: flag_variants flag_variants_flag_value_id_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_variants
    ADD CONSTRAINT flag_variants_flag_value_id_name_key UNIQUE (flag_value_id, name);


--
-- Name: flag_variants flag_variants_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_variants
    ADD CONSTRAINT flag_variants_pkey PRIMARY KEY (id);


--
-- Name: group_members group_members_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_members
    ADD CONSTRAINT group_members_pkey PRIMARY KEY (group_id, user_id);


--
-- Name: group_permissions group_permissions_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions
    ADD CONSTRAINT group_permissions_pkey PRIMARY KEY (id);


--
-- Name: groups groups_organization_id_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.groups
    ADD CONSTRAINT groups_organization_id_name_key UNIQUE (organization_id, name);


--
-- Name: groups groups_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.groups
    ADD CONSTRAINT groups_pkey PRIMARY KEY (id);


--
-- Name: invitation_groups invitation_groups_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invitation_groups
    ADD CONSTRAINT invitation_groups_pkey PRIMARY KEY (invitation_id, group_id);


--
-- Name: match_types match_types_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.match_types
    ADD CONSTRAINT match_types_pkey PRIMARY KEY (name);


--
-- Name: observed_context_keys observed_context_keys_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.observed_context_keys
    ADD CONSTRAINT observed_context_keys_pkey PRIMARY KEY (id);


--
-- Name: observed_context_keys observed_context_keys_project_id_key_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.observed_context_keys
    ADD CONSTRAINT observed_context_keys_project_id_key_key UNIQUE (project_id, key);


--
-- Name: org_members org_members_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.org_members
    ADD CONSTRAINT org_members_pkey PRIMARY KEY (organization_id, user_id);


--
-- Name: organization_invitations organization_invitations_organization_id_email_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_organization_id_email_key UNIQUE (organization_id, email);


--
-- Name: organization_invitations organization_invitations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_pkey PRIMARY KEY (id);


--
-- Name: organization_invitations organization_invitations_token_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_token_key UNIQUE (token);


--
-- Name: organizations organizations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organizations
    ADD CONSTRAINT organizations_pkey PRIMARY KEY (id);


--
-- Name: password_reset_tokens password_reset_tokens_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (id);


--
-- Name: password_reset_tokens password_reset_tokens_token_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_token_key UNIQUE (token);


--
-- Name: projects projects_organization_id_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.projects
    ADD CONSTRAINT projects_organization_id_name_key UNIQUE (organization_id, name);


--
-- Name: projects projects_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.projects
    ADD CONSTRAINT projects_pkey PRIMARY KEY (id);


--
-- Name: refresh_tokens refresh_tokens_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.refresh_tokens
    ADD CONSTRAINT refresh_tokens_pkey PRIMARY KEY (id);


--
-- Name: refresh_tokens refresh_tokens_token_hash_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.refresh_tokens
    ADD CONSTRAINT refresh_tokens_token_hash_key UNIQUE (token_hash);


--
-- Name: sdk_sse_connections sdk_active_sse_connections_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_sse_connections
    ADD CONSTRAINT sdk_active_sse_connections_pkey PRIMARY KEY (id);


--
-- Name: sdk_telemetry sdk_telemetry_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_telemetry
    ADD CONSTRAINT sdk_telemetry_pkey PRIMARY KEY (project_id, sdk_name, sdk_version);


--
-- Name: sdk_usage_metrics sdk_usage_metrics_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_usage_metrics
    ADD CONSTRAINT sdk_usage_metrics_pkey PRIMARY KEY (organization_id, project_id, environment_id, bucket_start);


--
-- Name: segment_rules segment_rules_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segment_rules
    ADD CONSTRAINT segment_rules_pkey PRIMARY KEY (id);


--
-- Name: segments segments_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segments
    ADD CONSTRAINT segments_pkey PRIMARY KEY (id);


--
-- Name: segments segments_project_id_name_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segments
    ADD CONSTRAINT segments_project_id_name_key UNIQUE (project_id, name);


--
-- Name: session_invalidations session_invalidations_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.session_invalidations
    ADD CONSTRAINT session_invalidations_pkey PRIMARY KEY (user_id);


--
-- Name: system_admins system_admins_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_admins
    ADD CONSTRAINT system_admins_pkey PRIMARY KEY (user_id);


--
-- Name: user_preferences user_preferences_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_preferences
    ADD CONSTRAINT user_preferences_pkey PRIMARY KEY (user_id);


--
-- Name: users users_email_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_email_key UNIQUE (email);


--
-- Name: users users_external_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_external_id_key UNIQUE (external_id);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: api_keys_single_primary_per_env; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX api_keys_single_primary_per_env ON public.api_keys USING btree (environment_id) WHERE (is_primary = true);


--
-- Name: api_keys_single_rotating_per_env; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX api_keys_single_rotating_per_env ON public.api_keys USING btree (environment_id) WHERE ((is_primary = false) AND (valid_until IS NOT NULL));


--
-- Name: api_keys_token_hash_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX api_keys_token_hash_idx ON public.api_keys USING btree (token_hash);


--
-- Name: audit_log_organization_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX audit_log_organization_id_idx ON public.audit_log USING btree (organization_id);


--
-- Name: feature_flags_project_id_key_active_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX feature_flags_project_id_key_active_idx ON public.feature_flags USING btree (project_id, key) WHERE (deleted_at IS NULL);


--
-- Name: feature_flags_project_id_name_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX feature_flags_project_id_name_idx ON public.feature_flags USING btree (project_id, name);


--
-- Name: group_permissions_env_scope_unique; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX group_permissions_env_scope_unique ON public.group_permissions USING btree (group_id, action, project_id, environment_id) WHERE (environment_id IS NOT NULL);


--
-- Name: group_permissions_org_scope_unique; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX group_permissions_org_scope_unique ON public.group_permissions USING btree (group_id, action) WHERE ((project_id IS NULL) AND (environment_id IS NULL));


--
-- Name: group_permissions_project_scope_unique; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX group_permissions_project_scope_unique ON public.group_permissions USING btree (group_id, action, project_id) WHERE ((project_id IS NOT NULL) AND (environment_id IS NULL));


--
-- Name: idx_audit_log_entity; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_log_entity ON public.audit_log USING btree (entity_type, entity_id);


--
-- Name: idx_audit_log_project_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_log_project_id ON public.audit_log USING btree (project_id);


--
-- Name: idx_audit_log_timestamp; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_log_timestamp ON public.audit_log USING btree ("timestamp" DESC);


--
-- Name: idx_audit_log_user_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_log_user_id ON public.audit_log USING btree (user_id);


--
-- Name: idx_device_codes_device_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_device_codes_device_code ON public.device_codes USING btree (device_code) WHERE (authorized_at IS NULL);


--
-- Name: idx_device_codes_expires; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_device_codes_expires ON public.device_codes USING btree (expires_at);


--
-- Name: idx_device_codes_user_code; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_device_codes_user_code ON public.device_codes USING btree (user_code) WHERE (authorized_at IS NULL);


--
-- Name: idx_email_confirmation_tokens_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_email_confirmation_tokens_token ON public.email_confirmation_tokens USING btree (token) WHERE (confirmed_at IS NULL);


--
-- Name: idx_email_confirmation_tokens_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_email_confirmation_tokens_user ON public.email_confirmation_tokens USING btree (user_id);



--
-- Name: idx_event_deliveries_destination_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_deliveries_destination_status ON public.event_deliveries USING btree (destination_id, status, next_attempt_at);


--
-- Name: idx_event_deliveries_status_schedule; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_deliveries_status_schedule ON public.event_deliveries USING btree (status, next_attempt_at, updated_at);


--
-- Name: idx_event_delivery_attempts_delivery_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_delivery_attempts_delivery_id ON public.event_delivery_attempts USING btree (delivery_id, attempt_no DESC);


--
-- Name: idx_event_destination_subscriptions_event_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_destination_subscriptions_event_type ON public.event_destination_subscriptions USING btree (event_type, destination_id);


--
-- Name: idx_event_destinations_environment_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_destinations_environment_enabled ON public.event_destinations USING btree (environment_id, enabled) WHERE (environment_id IS NOT NULL);


--
-- Name: idx_event_destinations_org_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_destinations_org_enabled ON public.event_destinations USING btree (org_id, enabled);


--
-- Name: idx_event_destinations_project_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_destinations_project_enabled ON public.event_destinations USING btree (project_id, enabled);


--
-- Name: idx_event_destinations_system_disabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_destinations_system_disabled ON public.event_destinations USING btree (disabled_by_system, disabled_at) WHERE (disabled_by_system = true);


--
-- Name: idx_event_outbox_environment_type_emitted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_outbox_environment_type_emitted ON public.event_outbox USING btree (environment_id, event_type, emitted_at DESC) WHERE (environment_id IS NOT NULL);


--
-- Name: idx_event_outbox_fanout_lease; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_outbox_fanout_lease ON public.event_outbox USING btree (status, lease_expires_at) WHERE ((status)::text = 'fanout_in_progress'::text);


--
-- Name: idx_event_outbox_project_type_emitted; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_outbox_project_type_emitted ON public.event_outbox USING btree (project_id, event_type, emitted_at DESC);


--
-- Name: idx_event_outbox_status_schedule; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_event_outbox_status_schedule ON public.event_outbox USING btree (status, next_attempt_at, emitted_at);


--
-- Name: idx_flag_rule_conditions_rule; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_flag_rule_conditions_rule ON public.flag_rule_conditions USING btree (flag_rule_id);


--
-- Name: idx_flag_rules_versions_lookup; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_flag_rules_versions_lookup ON public.flag_rules_versions USING btree (feature_flag_id, environment_id, version DESC);


--
-- Name: idx_flag_variants_flag_value; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_flag_variants_flag_value ON public.flag_variants USING btree (flag_value_id);


--
-- Name: idx_group_members_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_group_members_user ON public.group_members USING btree (user_id);


--
-- Name: idx_group_permissions_env; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_group_permissions_env ON public.group_permissions USING btree (environment_id) WHERE (environment_id IS NOT NULL);


--
-- Name: idx_group_permissions_group; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_group_permissions_group ON public.group_permissions USING btree (group_id);


--
-- Name: idx_group_permissions_project; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_group_permissions_project ON public.group_permissions USING btree (project_id) WHERE (project_id IS NOT NULL);


--
-- Name: idx_groups_org; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_groups_org ON public.groups USING btree (organization_id);


--
-- Name: idx_observed_context_keys_project; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_observed_context_keys_project ON public.observed_context_keys USING btree (project_id);


--
-- Name: idx_org_invitations_email; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_org_invitations_email ON public.organization_invitations USING btree (email);


--
-- Name: idx_org_invitations_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_org_invitations_token ON public.organization_invitations USING btree (token);


--
-- Name: idx_org_members_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_org_members_user ON public.org_members USING btree (user_id);


--
-- Name: idx_password_reset_tokens_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_password_reset_tokens_token ON public.password_reset_tokens USING btree (token) WHERE (used_at IS NULL);


--
-- Name: idx_password_reset_tokens_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_password_reset_tokens_user ON public.password_reset_tokens USING btree (user_id);


--
-- Name: idx_refresh_tokens_hash; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_refresh_tokens_hash ON public.refresh_tokens USING btree (token_hash) WHERE (revoked_at IS NULL);


--
-- Name: idx_refresh_tokens_user_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_refresh_tokens_user_id ON public.refresh_tokens USING btree (user_id);


--
-- Name: idx_sdk_active_sse_connections_connected; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_active_sse_connections_connected ON public.sdk_sse_connections USING btree (connected_at);


--
-- Name: idx_sdk_active_sse_connections_env; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_active_sse_connections_env ON public.sdk_sse_connections USING btree (environment_id);


--
-- Name: idx_sdk_sse_connections_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_sse_connections_active ON public.sdk_sse_connections USING btree (environment_id) WHERE (disconnected_at IS NULL);


--
-- Name: idx_sdk_sse_connections_stale; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_sse_connections_stale ON public.sdk_sse_connections USING btree (last_accumulated_at) WHERE (disconnected_at IS NULL);


--
-- Name: idx_sdk_telemetry_client_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_telemetry_client_type ON public.sdk_telemetry USING btree (project_id, client_type);


--
-- Name: idx_sdk_telemetry_last_seen; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_telemetry_last_seen ON public.sdk_telemetry USING btree (last_seen_at);


--
-- Name: idx_sdk_telemetry_project_id; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_telemetry_project_id ON public.sdk_telemetry USING btree (project_id);


--
-- Name: idx_sdk_usage_metrics_env; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_usage_metrics_env ON public.sdk_usage_metrics USING btree (environment_id, bucket_start);


--
-- Name: idx_sdk_usage_metrics_org_bucket; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_usage_metrics_org_bucket ON public.sdk_usage_metrics USING btree (organization_id, bucket_start);


--
-- Name: idx_sdk_usage_metrics_project; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sdk_usage_metrics_project ON public.sdk_usage_metrics USING btree (project_id, bucket_start);


--
-- Name: organizations_name_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX organizations_name_idx ON public.organizations USING btree (name);


--
-- Name: projects_name_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX projects_name_idx ON public.projects USING btree (name);


--
-- Name: projects_organization_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX projects_organization_id_idx ON public.projects USING btree (organization_id);


--
-- Name: session_invalidations_invalid_before_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX session_invalidations_invalid_before_idx ON public.session_invalidations USING btree (invalid_before);


--
-- Name: users_external_id_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX users_external_id_idx ON public.users USING btree (external_id);


--
-- Name: ux_event_destinations_project_name; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX ux_event_destinations_project_name ON public.event_destinations USING btree (project_id, name);


--
-- Name: api_keys api_keys_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER api_keys_notify AFTER INSERT OR DELETE OR UPDATE ON public.api_keys FOR EACH ROW EXECUTE FUNCTION public.notify_api_key_change();


--
-- Name: feature_flags feature_flags_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER feature_flags_notify AFTER INSERT OR DELETE OR UPDATE ON public.feature_flags FOR EACH ROW EXECUTE FUNCTION public.notify_flag_change();


--
-- Name: flag_values flag_values_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER flag_values_notify AFTER INSERT OR DELETE OR UPDATE ON public.flag_values FOR EACH ROW EXECUTE FUNCTION public.notify_flag_change();


--
-- Name: group_members group_members_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER group_members_notify AFTER INSERT OR DELETE OR UPDATE ON public.group_members FOR EACH ROW EXECUTE FUNCTION public.notify_permission_change();


--
-- Name: group_permissions group_permissions_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER group_permissions_notify AFTER INSERT OR DELETE OR UPDATE ON public.group_permissions FOR EACH ROW EXECUTE FUNCTION public.notify_permission_change();


--
-- Name: groups groups_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER groups_notify AFTER INSERT OR DELETE OR UPDATE ON public.groups FOR EACH ROW EXECUTE FUNCTION public.notify_permission_change();


--
-- Name: org_members org_members_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER org_members_notify AFTER INSERT OR DELETE OR UPDATE ON public.org_members FOR EACH ROW EXECUTE FUNCTION public.notify_permission_change();


--
-- Name: segment_rules segment_rules_notify; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER segment_rules_notify AFTER INSERT OR DELETE OR UPDATE ON public.segment_rules FOR EACH ROW EXECUTE FUNCTION public.notify_flag_change();


--
-- Name: api_keys api_keys_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.api_keys
    ADD CONSTRAINT api_keys_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: audit_log audit_log_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: audit_log audit_log_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: audit_log audit_log_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE SET NULL;


--
-- Name: device_codes device_codes_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.device_codes
    ADD CONSTRAINT device_codes_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: email_confirmation_tokens email_confirmation_tokens_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.email_confirmation_tokens
    ADD CONSTRAINT email_confirmation_tokens_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: environments environments_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.environments
    ADD CONSTRAINT environments_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: event_deliveries event_deliveries_destination_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries
    ADD CONSTRAINT event_deliveries_destination_id_fkey FOREIGN KEY (destination_id) REFERENCES public.event_destinations(id) ON DELETE CASCADE;


--
-- Name: event_deliveries event_deliveries_event_outbox_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_deliveries
    ADD CONSTRAINT event_deliveries_event_outbox_id_fkey FOREIGN KEY (event_outbox_id) REFERENCES public.event_outbox(id) ON DELETE CASCADE;


--
-- Name: event_delivery_attempts event_delivery_attempts_delivery_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_delivery_attempts
    ADD CONSTRAINT event_delivery_attempts_delivery_id_fkey FOREIGN KEY (delivery_id) REFERENCES public.event_deliveries(id) ON DELETE CASCADE;


--
-- Name: event_destination_subscriptions event_destination_subscriptions_destination_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destination_subscriptions
    ADD CONSTRAINT event_destination_subscriptions_destination_id_fkey FOREIGN KEY (destination_id) REFERENCES public.event_destinations(id) ON DELETE CASCADE;


--
-- Name: event_destinations event_destinations_created_by_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations
    ADD CONSTRAINT event_destinations_created_by_fkey FOREIGN KEY (created_by) REFERENCES public.users(id) ON DELETE SET NULL;


--
-- Name: event_destinations event_destinations_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations
    ADD CONSTRAINT event_destinations_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: event_destinations event_destinations_org_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations
    ADD CONSTRAINT event_destinations_org_id_fkey FOREIGN KEY (org_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: event_destinations event_destinations_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_destinations
    ADD CONSTRAINT event_destinations_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: event_outbox event_outbox_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox
    ADD CONSTRAINT event_outbox_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: event_outbox event_outbox_org_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox
    ADD CONSTRAINT event_outbox_org_id_fkey FOREIGN KEY (org_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: event_outbox event_outbox_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_outbox
    ADD CONSTRAINT event_outbox_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: feature_flags feature_flags_deleted_by_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.feature_flags
    ADD CONSTRAINT feature_flags_deleted_by_fkey FOREIGN KEY (deleted_by) REFERENCES public.users(id) ON DELETE SET NULL;


--
-- Name: feature_flags feature_flags_flag_value_type_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.feature_flags
    ADD CONSTRAINT feature_flags_flag_value_type_fkey FOREIGN KEY (flag_value_type) REFERENCES public.flag_value_types(name);


--
-- Name: feature_flags feature_flags_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.feature_flags
    ADD CONSTRAINT feature_flags_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: flag_match_rules flag_match_rules_flag_value_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_match_rules
    ADD CONSTRAINT flag_match_rules_flag_value_id_fkey FOREIGN KEY (flag_value_id) REFERENCES public.flag_values(id) ON DELETE CASCADE;


--
-- Name: flag_match_rules flag_match_rules_segment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_match_rules
    ADD CONSTRAINT flag_match_rules_segment_id_fkey FOREIGN KEY (segment_id) REFERENCES public.segments(id);


--
-- Name: flag_rule_conditions flag_rule_conditions_flag_rule_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rule_conditions
    ADD CONSTRAINT flag_rule_conditions_flag_rule_id_fkey FOREIGN KEY (flag_rule_id) REFERENCES public.flag_match_rules(id) ON DELETE CASCADE;


--
-- Name: flag_rule_conditions flag_rule_conditions_match_type_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rule_conditions
    ADD CONSTRAINT flag_rule_conditions_match_type_fkey FOREIGN KEY (match_type) REFERENCES public.match_types(name);


--
-- Name: flag_rules_versions flag_rules_versions_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions
    ADD CONSTRAINT flag_rules_versions_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: flag_rules_versions flag_rules_versions_feature_flag_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions
    ADD CONSTRAINT flag_rules_versions_feature_flag_id_fkey FOREIGN KEY (feature_flag_id) REFERENCES public.feature_flags(id) ON DELETE CASCADE;


--
-- Name: flag_rules_versions flag_rules_versions_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_rules_versions
    ADD CONSTRAINT flag_rules_versions_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE SET NULL;


--
-- Name: flag_values flag_values_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_values
    ADD CONSTRAINT flag_values_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: flag_values flag_values_feature_flag_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_values
    ADD CONSTRAINT flag_values_feature_flag_id_fkey FOREIGN KEY (feature_flag_id) REFERENCES public.feature_flags(id) ON DELETE CASCADE;


--
-- Name: flag_variants flag_variants_flag_value_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flag_variants
    ADD CONSTRAINT flag_variants_flag_value_id_fkey FOREIGN KEY (flag_value_id) REFERENCES public.flag_values(id) ON DELETE CASCADE;


--
-- Name: group_members group_members_group_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_members
    ADD CONSTRAINT group_members_group_id_fkey FOREIGN KEY (group_id) REFERENCES public.groups(id) ON DELETE CASCADE;


--
-- Name: group_members group_members_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_members
    ADD CONSTRAINT group_members_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: group_permissions group_permissions_action_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions
    ADD CONSTRAINT group_permissions_action_fkey FOREIGN KEY (action) REFERENCES public.actions(name);


--
-- Name: group_permissions group_permissions_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions
    ADD CONSTRAINT group_permissions_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: group_permissions group_permissions_group_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions
    ADD CONSTRAINT group_permissions_group_id_fkey FOREIGN KEY (group_id) REFERENCES public.groups(id) ON DELETE CASCADE;


--
-- Name: group_permissions group_permissions_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.group_permissions
    ADD CONSTRAINT group_permissions_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: groups groups_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.groups
    ADD CONSTRAINT groups_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: invitation_groups invitation_groups_group_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invitation_groups
    ADD CONSTRAINT invitation_groups_group_id_fkey FOREIGN KEY (group_id) REFERENCES public.groups(id) ON DELETE CASCADE;


--
-- Name: invitation_groups invitation_groups_invitation_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.invitation_groups
    ADD CONSTRAINT invitation_groups_invitation_id_fkey FOREIGN KEY (invitation_id) REFERENCES public.organization_invitations(id) ON DELETE CASCADE;


--
-- Name: observed_context_keys observed_context_keys_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.observed_context_keys
    ADD CONSTRAINT observed_context_keys_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: org_members org_members_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.org_members
    ADD CONSTRAINT org_members_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: org_members org_members_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.org_members
    ADD CONSTRAINT org_members_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: organization_invitations organization_invitations_accepted_by_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_accepted_by_fkey FOREIGN KEY (accepted_by) REFERENCES public.users(id) ON DELETE SET NULL;


--
-- Name: organization_invitations organization_invitations_invited_by_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_invited_by_fkey FOREIGN KEY (invited_by) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: organization_invitations organization_invitations_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.organization_invitations
    ADD CONSTRAINT organization_invitations_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: password_reset_tokens password_reset_tokens_created_by_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_created_by_fkey FOREIGN KEY (created_by) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: password_reset_tokens password_reset_tokens_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: projects projects_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.projects
    ADD CONSTRAINT projects_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: refresh_tokens refresh_tokens_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.refresh_tokens
    ADD CONSTRAINT refresh_tokens_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: sdk_sse_connections sdk_active_sse_connections_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_sse_connections
    ADD CONSTRAINT sdk_active_sse_connections_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: sdk_telemetry sdk_telemetry_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_telemetry
    ADD CONSTRAINT sdk_telemetry_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: sdk_usage_metrics sdk_usage_metrics_environment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_usage_metrics
    ADD CONSTRAINT sdk_usage_metrics_environment_id_fkey FOREIGN KEY (environment_id) REFERENCES public.environments(id) ON DELETE CASCADE;


--
-- Name: sdk_usage_metrics sdk_usage_metrics_organization_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_usage_metrics
    ADD CONSTRAINT sdk_usage_metrics_organization_id_fkey FOREIGN KEY (organization_id) REFERENCES public.organizations(id) ON DELETE CASCADE;


--
-- Name: sdk_usage_metrics sdk_usage_metrics_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sdk_usage_metrics
    ADD CONSTRAINT sdk_usage_metrics_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: segment_rules segment_rules_match_type_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segment_rules
    ADD CONSTRAINT segment_rules_match_type_fkey FOREIGN KEY (match_type) REFERENCES public.match_types(name);


--
-- Name: segment_rules segment_rules_segment_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segment_rules
    ADD CONSTRAINT segment_rules_segment_id_fkey FOREIGN KEY (segment_id) REFERENCES public.segments(id) ON DELETE CASCADE;


--
-- Name: segments segments_project_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.segments
    ADD CONSTRAINT segments_project_id_fkey FOREIGN KEY (project_id) REFERENCES public.projects(id) ON DELETE CASCADE;


--
-- Name: session_invalidations session_invalidations_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.session_invalidations
    ADD CONSTRAINT session_invalidations_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: system_admins system_admins_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.system_admins
    ADD CONSTRAINT system_admins_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--
-- Name: user_preferences user_preferences_user_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.user_preferences
    ADD CONSTRAINT user_preferences_user_id_fkey FOREIGN KEY (user_id) REFERENCES public.users(id) ON DELETE CASCADE;


--

-- Reference data
INSERT INTO public.actions (name) VALUES ('org:read');
INSERT INTO public.actions (name) VALUES ('org:manage');
INSERT INTO public.actions (name) VALUES ('org:member_manage');
INSERT INTO public.actions (name) VALUES ('org:project_create');
INSERT INTO public.actions (name) VALUES ('project:read');
INSERT INTO public.actions (name) VALUES ('project:manage');
INSERT INTO public.actions (name) VALUES ('project:segment_manage');
INSERT INTO public.actions (name) VALUES ('project:flag_manage');
INSERT INTO public.actions (name) VALUES ('project:audit_log_read');
INSERT INTO public.actions (name) VALUES ('project:env_create');
INSERT INTO public.actions (name) VALUES ('env:manage');
INSERT INTO public.actions (name) VALUES ('env:flag_rule_manage');
INSERT INTO public.actions (name) VALUES ('env:api_key_manage');
INSERT INTO public.actions (name) VALUES ('org:analytics_read');
INSERT INTO public.flag_value_types (name) VALUES ('Boolean');
INSERT INTO public.flag_value_types (name) VALUES ('String');
INSERT INTO public.flag_value_types (name) VALUES ('Integer');
INSERT INTO public.flag_value_types (name) VALUES ('Decimal');
INSERT INTO public.flag_value_types (name) VALUES ('Object');
INSERT INTO public.match_types (name) VALUES ('Equals');
INSERT INTO public.match_types (name) VALUES ('Contains');
INSERT INTO public.match_types (name) VALUES ('StartsWith');
INSERT INTO public.match_types (name) VALUES ('EndsWith');
INSERT INTO public.match_types (name) VALUES ('MatchesRegex');
INSERT INTO public.match_types (name) VALUES ('EqualsIgnoreCase');
INSERT INTO public.match_types (name) VALUES ('InSegment');
INSERT INTO public.match_types (name) VALUES ('NumberEquals');
INSERT INTO public.match_types (name) VALUES ('NumberGreaterThan');
INSERT INTO public.match_types (name) VALUES ('NumberGreaterThanOrEqual');
INSERT INTO public.match_types (name) VALUES ('NumberLessThan');
INSERT INTO public.match_types (name) VALUES ('NumberLessThanOrEqual');
