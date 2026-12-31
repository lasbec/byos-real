CREATE TABLE IF NOT EXISTS settings (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    registration text NOT NULL DEFAULT 'invite' CHECK (registration IN ('invite','open','approval','closed')),
    realmojis text[] NOT NULL DEFAULT ARRAY['🙃','😏','🤩','😬','🤭'] CHECK (cardinality(realmojis)=5),
    invite_days integer NOT NULL DEFAULT 7 CHECK (invite_days BETWEEN 1 AND 36500),
    invite_uses integer NOT NULL DEFAULT 1 CHECK (invite_uses >= 1),
    friends_only boolean NOT NULL,
    retention_days integer NOT NULL DEFAULT 0 CHECK (retention_days >= 0),
    timezone text NOT NULL,
    start_hour integer NOT NULL CHECK (start_hour >= 0),
    end_hour integer NOT NULL CHECK (end_hour <= 24 AND end_hour > start_hour),
    window_seconds integer NOT NULL CHECK (window_seconds BETWEEN 1 AND 86400)
);

CREATE TABLE IF NOT EXISTS members (
    name text PRIMARY KEY,
    password_hash text NOT NULL,
    invitation_right text NOT NULL DEFAULT 'none' CHECK (invitation_right IN ('none','invitation','extended')),
    display_name text NOT NULL DEFAULT '' CHECK (length(display_name)<=60),
    share_locality boolean NOT NULL DEFAULT false,
    first_camera text NOT NULL DEFAULT 'front' CHECK (first_camera IN ('front','rear')),
    bio text NOT NULL DEFAULT '' CHECK (length(bio)<=300),
    pending boolean NOT NULL DEFAULT false,
    suspended boolean NOT NULL DEFAULT false
);

CREATE TABLE IF NOT EXISTS invitations (
    code text PRIMARY KEY,
    id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    creator text REFERENCES members,
    grant_right text NOT NULL DEFAULT 'none' CHECK (grant_right IN ('none','invitation','extended')),
    created timestamptz NOT NULL DEFAULT now(),
    expires timestamptz DEFAULT now() + interval '168 hours',
    revoked boolean NOT NULL DEFAULT false,
    max_uses integer NOT NULL DEFAULT 1 CHECK (max_uses >= 0),
    uses bigint NOT NULL DEFAULT 0 CHECK (uses >= 0 AND (max_uses = 0 OR uses <= max_uses))
);

CREATE OR REPLACE VIEW invitation_details AS
    SELECT *, coalesce(floor(extract(epoch FROM expires))::bigint, 0) AS expires_at,
        CASE WHEN revoked THEN 'revoked'
             WHEN expires <= clock_timestamp() THEN 'expired'
             WHEN max_uses > 0 AND uses >= max_uses THEN 'exhausted'
             ELSE 'active' END AS status
    FROM invitations;

CREATE INDEX IF NOT EXISTS invitation_creator ON invitations (creator);

CREATE OR REPLACE FUNCTION revoke_invitations() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE invitations SET revoked=true FROM settings
    WHERE creator=NEW.name AND NOT revoked AND (
        NEW.suspended OR NEW.invitation_right='none' OR
        (NEW.invitation_right='invitation' AND OLD.invitation_right='extended' AND
         (grant_right<>'none' OR max_uses=0 OR max_uses>invite_uses OR
          expires IS NULL OR expires>created+invite_days*interval '24 hours'))
    );
    RETURN NEW;
END $$;

CREATE OR REPLACE TRIGGER invitation_access AFTER UPDATE OF suspended,invitation_right ON members
    FOR EACH ROW EXECUTE FUNCTION revoke_invitations();

CREATE TABLE IF NOT EXISTS sessions (
    digest bytea PRIMARY KEY,
    member text NOT NULL REFERENCES members,
    expires timestamptz NOT NULL DEFAULT now() + interval '30 days'
);

CREATE OR REPLACE FUNCTION revoke_sessions() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM sessions WHERE member = NEW.name;
    RETURN NEW;
END $$;

CREATE OR REPLACE TRIGGER suspension AFTER UPDATE OF suspended ON members
    FOR EACH ROW WHEN (NEW.suspended) EXECUTE FUNCTION revoke_sessions();

CREATE TABLE IF NOT EXISTS approvals (
    member text REFERENCES members,
    friend text REFERENCES members,
    PRIMARY KEY (member, friend),
    CHECK (member <> friend)
);

CREATE TABLE IF NOT EXISTS prompts (
    day date PRIMARY KEY,
    start_at bigint UNIQUE NOT NULL,
    deadline bigint NOT NULL CHECK (deadline > start_at)
);

CREATE TABLE IF NOT EXISTS posts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    author text NOT NULL REFERENCES members,
    prompt bigint NOT NULL REFERENCES prompts(start_at),
    locality text NOT NULL DEFAULT '' CHECK (length(locality)<=64),
    captured_at bigint,
    title text NOT NULL DEFAULT '' CHECK (length(title)<=64),
    excuse text NOT NULL DEFAULT '' CHECK (length(excuse)<=36),
    late boolean NOT NULL,
    UNIQUE (prompt, author)
);

CREATE TABLE IF NOT EXISTS pending_deletions (
    id uuid PRIMARY KEY,
    due_at timestamptz NOT NULL DEFAULT now() + interval '1 minute'
);

CREATE OR REPLACE FUNCTION mutual_friends(viewer text)
RETURNS TABLE(friend text) LANGUAGE sql STABLE AS $$
    SELECT sent.friend FROM approvals sent
    JOIN approvals received ON received.member=sent.friend AND received.friend=sent.member
    WHERE sent.member=viewer
$$;

CREATE OR REPLACE FUNCTION visible_posts(viewer text, active bigint)
RETURNS SETOF posts LANGUAGE sql STABLE AS $$
    SELECT p.* FROM posts p JOIN members m ON m.name = p.author
    WHERE NOT m.suspended AND (
        p.author = viewer OR (
            p.prompt = active AND
            EXISTS (SELECT FROM posts WHERE author = viewer AND prompt = active) AND
            (NOT (SELECT friends_only FROM settings) OR p.author IN (SELECT friend FROM mutual_friends(viewer)))
        )
    )
$$;

CREATE OR REPLACE FUNCTION queue_media_removal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO pending_deletions VALUES (OLD.id, now());
    RETURN OLD;
END $$;

CREATE OR REPLACE TRIGGER remove_media AFTER DELETE ON posts
    FOR EACH ROW EXECUTE FUNCTION queue_media_removal();

CREATE TABLE IF NOT EXISTS replies (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    parent uuid NOT NULL REFERENCES posts ON DELETE CASCADE,
    responder uuid NOT NULL REFERENCES posts ON DELETE CASCADE,
    slot integer CHECK (slot IS NULL OR (slot BETWEEN 1 AND 5 AND body='')),
    body text NOT NULL CHECK (length(body) <= 1000),
    created timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX IF NOT EXISTS replies_parent ON replies(parent);
CREATE INDEX IF NOT EXISTS replies_responder ON replies(responder);

CREATE OR REPLACE TRIGGER remove_reaction AFTER DELETE ON replies
    FOR EACH ROW WHEN (OLD.body = '' AND OLD.slot IS NULL) EXECUTE FUNCTION queue_media_removal();

CREATE OR REPLACE FUNCTION visible_replies(viewer text, active bigint)
RETURNS TABLE(id uuid, parent uuid, author text, body text, created timestamptz)
LANGUAGE sql STABLE AS $$
    WITH allowed AS (SELECT * FROM visible_posts(viewer, active) WHERE prompt=active)
    SELECT r.id, r.parent, a.author, r.body, r.created
    FROM replies r JOIN allowed p ON p.id=r.parent JOIN allowed a ON a.id=r.responder
$$;

CREATE UNIQUE INDEX IF NOT EXISTS one_realmoji ON replies(parent,responder) WHERE slot IS NOT NULL;

CREATE TABLE IF NOT EXISTS excuses (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    body text UNIQUE NOT NULL CHECK (length(body) BETWEEN 1 AND 36)
);

CREATE TABLE IF NOT EXISTS selfies (
    member text REFERENCES members ON DELETE CASCADE,
    slot integer CHECK (slot BETWEEN 1 AND 5),
    id uuid NOT NULL UNIQUE,
    PRIMARY KEY (member, slot)
);

CREATE OR REPLACE TRIGGER remove_selfie AFTER DELETE OR UPDATE OF id ON selfies
    FOR EACH ROW EXECUTE FUNCTION queue_media_removal();

CREATE TABLE IF NOT EXISTS recent_excuses (
    member text REFERENCES members ON DELETE CASCADE,
    excuse uuid REFERENCES excuses ON DELETE CASCADE,
    chosen timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (member, excuse)
);

CREATE TABLE IF NOT EXISTS pending_excuses (
    member text PRIMARY KEY REFERENCES members ON DELETE CASCADE,
    prompt bigint NOT NULL REFERENCES prompts(start_at),
    excuse uuid NOT NULL REFERENCES excuses ON DELETE CASCADE
);
