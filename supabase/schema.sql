-- =============================================================================
-- LAC - Labourers-Attendance and Calculator — Complete Supabase PostgreSQL Schema, RLS & RPCs
-- Run this entire script ONCE in your Supabase SQL Editor (https://supabase.com/dashboard).
-- Idempotent: safe to re-run if updating policies or functions.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- -----------------------------------------------------------------------------
-- 1. CORE TABLES
-- -----------------------------------------------------------------------------

-- Users / Accounts (identified strictly by auth.users.id; repeated mobile numbers allowed)
CREATE TABLE IF NOT EXISTS public.users (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'LABOUR' CHECK (role IN ('LABOUR', 'CONTRACTOR', 'GUEST')),
    contractor_unlocked BOOLEAN NOT NULL DEFAULT FALSE,
    contractor_unlocked_at TIMESTAMPTZ,
    contractor_duration_days INT NOT NULL DEFAULT 90,
    contractor_unlock_method TEXT NOT NULL DEFAULT '',
    subscription_active BOOLEAN NOT NULL DEFAULT FALSE,
    subscription_product_id TEXT NOT NULL DEFAULT '',
    display_name TEXT NOT NULL DEFAULT '',
    email TEXT NOT NULL DEFAULT '',
    google_photo_url TEXT NOT NULL DEFAULT '',
    mobile_number TEXT NOT NULL DEFAULT '', -- normal profile field, duplicates explicitly allowed
    mobile_otp_verified BOOLEAN NOT NULL DEFAULT FALSE,
    company_name TEXT NOT NULL DEFAULT '',
    city TEXT NOT NULL DEFAULT '',
    address TEXT NOT NULL DEFAULT '',
    language_code TEXT NOT NULL DEFAULT 'en',
    theme_mode TEXT NOT NULL DEFAULT 'light' CHECK (theme_mode IN ('light', 'dark')),
    profile_completed BOOLEAN NOT NULL DEFAULT FALSE,
    privacy_consent_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    sample_seeded BOOLEAN NOT NULL DEFAULT FALSE,
    kyc_status TEXT NOT NULL DEFAULT 'PENDING',
    kyc_id_type TEXT NOT NULL DEFAULT 'Aadhaar Card',
    kyc_id_number TEXT NOT NULL DEFAULT '',
    kyc_selfie_uri TEXT NOT NULL DEFAULT '',
    kyc_reject_reason TEXT NOT NULL DEFAULT '',
    date_of_birth TEXT NOT NULL DEFAULT '',
    server_clock_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_sign_in_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Labourer public profiles (18+ enforced, real labourers only)
CREATE TABLE IF NOT EXISTS public.labour_profiles (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    full_name TEXT NOT NULL DEFAULT '',
    photo_uri TEXT NOT NULL DEFAULT '' CHECK (char_length(photo_uri) <= 40000),
    avatar_color_index INT NOT NULL DEFAULT 0,
    date_of_birth TEXT NOT NULL DEFAULT '',
    age INT NOT NULL DEFAULT 18 CHECK (age >= 18),
    gender TEXT NOT NULL DEFAULT 'MALE',
    occupation TEXT NOT NULL DEFAULT 'Mason',
    experience_years INT NOT NULL DEFAULT 0,
    education TEXT NOT NULL DEFAULT '10th',
    languages TEXT[] NOT NULL DEFAULT ARRAY['Hindi'],
    village TEXT NOT NULL DEFAULT '',
    district TEXT NOT NULL DEFAULT '',
    state TEXT NOT NULL DEFAULT '',
    pincode TEXT NOT NULL DEFAULT '',
    full_address TEXT NOT NULL DEFAULT '',
    latitude DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    longitude DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    work_timings TEXT NOT NULL DEFAULT '8:00 AM - 5:00 PM',
    expected_daily_wage INT NOT NULL DEFAULT 0,
    available_for_work BOOLEAN NOT NULL DEFAULT TRUE,
    consent_visible BOOLEAN NOT NULL DEFAULT FALSE,
    phone_verified BOOLEAN NOT NULL DEFAULT FALSE,
    rating DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    rating_count INT NOT NULL DEFAULT 0,
    last_rated_hire_id TEXT NOT NULL DEFAULT '',
    total_days_worked INT NOT NULL DEFAULT 0,
    sample_record BOOLEAN NOT NULL DEFAULT FALSE CHECK (sample_record = FALSE),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_labour_profiles_user_id ON public.labour_profiles(user_id);
CREATE INDEX IF NOT EXISTS idx_labour_profiles_visible ON public.labour_profiles(consent_visible, available_for_work);

-- Labourer contact & UPI payment details (duplicates in mobile_number allowed)
CREATE TABLE IF NOT EXISTS public.payment_details (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    labour_id TEXT NOT NULL,
    mobile_number TEXT NOT NULL DEFAULT '',
    upi_id TEXT NOT NULL DEFAULT '',
    consent_subscribed_contact BOOLEAN NOT NULL DEFAULT FALSE,
    approved_contractor_ids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_payment_details_user_id ON public.payment_details(user_id);

-- Contact requests
CREATE TABLE IF NOT EXISTS public.contact_requests (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    company_name TEXT NOT NULL DEFAULT '',
    site_name TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    message TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'PENDING',
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    dismissed_by_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_contact_requests_participants ON public.contact_requests USING GIN(participant_uids);

-- Hire requests (work offers & reply chat history)
CREATE TABLE IF NOT EXISTS public.hire_requests (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    company_name TEXT NOT NULL DEFAULT '',
    sender_role TEXT NOT NULL DEFAULT 'CONTRACTOR',
    job_title TEXT NOT NULL DEFAULT '',
    site_name TEXT NOT NULL DEFAULT '',
    general_place TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    offered_daily_wage INT NOT NULL DEFAULT 700,
    start_date TEXT NOT NULL DEFAULT '',
    notes TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'PENDING',
    reply_history TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    dismissed_by_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    rated BOOLEAN NOT NULL DEFAULT FALSE,
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_hire_requests_participants ON public.hire_requests USING GIN(participant_uids);

-- Offer private full addresses (visible to labourer ONLY after offer is ACCEPTED/COMPLETED)
CREATE TABLE IF NOT EXISTS public.offer_addresses (
    id TEXT PRIMARY KEY,
    hire_id TEXT NOT NULL UNIQUE,
    sender_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    full_address TEXT NOT NULL DEFAULT '',
    sender_phone TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Worker ratings (1-5 stars, once per completed job)
CREATE TABLE IF NOT EXISTS public.worker_ratings (
    id TEXT PRIMARY KEY,
    hire_id TEXT NOT NULL UNIQUE,
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    stars INT NOT NULL CHECK (stars BETWEEN 1 AND 5),
    comment TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_worker_ratings_labour ON public.worker_ratings(labour_id);

-- Monthly attendance sheets (Contractor edits enforced server-side via accepted offer)
CREATE TABLE IF NOT EXISTS public.attendance (
    id TEXT PRIMARY KEY,
    hire_id TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    site_name TEXT NOT NULL DEFAULT '',
    year_month TEXT NOT NULL,
    daily_wage INT NOT NULL DEFAULT 700,
    overtime_rate INT NOT NULL DEFAULT 100,
    day_statuses JSONB NOT NULL DEFAULT '{}'::JSONB,
    day_overtime JSONB NOT NULL DEFAULT '{}'::JSONB,
    day_check_ins JSONB NOT NULL DEFAULT '{}'::JSONB,
    day_check_outs JSONB NOT NULL DEFAULT '{}'::JSONB,
    day_sites JSONB NOT NULL DEFAULT '{}'::JSONB,
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_attendance_participants ON public.attendance USING GIN(participant_uids);

-- Immutable attendance audit trail + labourer notifications
CREATE TABLE IF NOT EXISTS public.attendance_logs (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    attendance_id TEXT NOT NULL,
    hire_id TEXT NOT NULL DEFAULT '',
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    year_month TEXT NOT NULL,
    day_key TEXT NOT NULL,
    old_status TEXT NOT NULL DEFAULT 'UNMARKED',
    new_status TEXT NOT NULL,
    old_overtime DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    new_overtime DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    editor_uid TEXT NOT NULL,
    editor_name TEXT NOT NULL DEFAULT '',
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    dismissed_by_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    edited_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_attendance_logs_participants ON public.attendance_logs USING GIN(participant_uids);

-- Salary records
CREATE TABLE IF NOT EXISTS public.salary_records (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    labour_id TEXT NOT NULL,
    labour_owner_uid TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    site_name TEXT NOT NULL DEFAULT '',
    year_month TEXT NOT NULL,
    daily_wage INT NOT NULL DEFAULT 700,
    days_present INT NOT NULL DEFAULT 0,
    half_days INT NOT NULL DEFAULT 0,
    overtime_hours DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    overtime_rate INT NOT NULL DEFAULT 100,
    bonus INT NOT NULL DEFAULT 0,
    advance INT NOT NULL DEFAULT 0,
    deductions INT NOT NULL DEFAULT 0,
    net_payable INT NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'PENDING',
    upi_ref TEXT NOT NULL DEFAULT '',
    paid_date TEXT NOT NULL DEFAULT '',
    labour_confirmation TEXT NOT NULL DEFAULT 'AWAITING',
    dispute_note TEXT NOT NULL DEFAULT '',
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    dismissed_by_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_salary_records_participants ON public.salary_records USING GIN(participant_uids);

-- UPI ₹49 Contractor Unlock Requests & permanent unique UTR claims
CREATE TABLE IF NOT EXISTS public.utr_claims (
    utr TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    request_id TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.payment_unlock_requests (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    user_id TEXT NOT NULL,
    user_name TEXT NOT NULL DEFAULT '',
    user_email TEXT NOT NULL DEFAULT '',
    mobile_number TEXT NOT NULL DEFAULT '',
    amount INT NOT NULL DEFAULT 49 CHECK (amount = 49),
    upi_number TEXT NOT NULL DEFAULT '',
    payee_name TEXT NOT NULL DEFAULT '',
    utr TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    rejection_reason TEXT NOT NULL DEFAULT '',
    reviewed_by TEXT NOT NULL DEFAULT '',
    reviewed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_payment_unlock_user ON public.payment_unlock_requests(user_id);

-- Admin Payment QR config
CREATE TABLE IF NOT EXISTS public.payment_config (
    id TEXT PRIMARY KEY,
    qr_image_data_uri TEXT NOT NULL DEFAULT '',
    upi_vpa TEXT NOT NULL DEFAULT '',
    amount_inr INT NOT NULL DEFAULT 49,
    duration_days INT NOT NULL DEFAULT 90,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Server-only Redeem Code config (SHA-256 of BHARATH162907 seeded; ZERO non-admin read access)
CREATE TABLE IF NOT EXISTS public.redeem_config (
    id TEXT PRIMARY KEY,
    code_hash TEXT NOT NULL,
    code_label TEXT NOT NULL DEFAULT 'BH***07',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.redeem_status (
    id TEXT PRIMARY KEY,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    max_uses INT NOT NULL DEFAULT 0, -- 0 = unlimited
    used_count INT NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.redeem_redemptions (
    id TEXT PRIMARY KEY, -- equals user_id -> strictly once per user
    user_id TEXT NOT NULL UNIQUE,
    user_name TEXT NOT NULL DEFAULT '',
    user_email TEXT NOT NULL DEFAULT '',
    mobile_number TEXT NOT NULL DEFAULT '',
    code_hash TEXT NOT NULL,
    code_label TEXT NOT NULL DEFAULT '',
    redeemed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.redeem_rate_limits (
    id TEXT PRIMARY KEY, -- equals user_id
    user_id TEXT NOT NULL UNIQUE,
    failed_count INT NOT NULL DEFAULT 0,
    last_failed_at TIMESTAMPTZ,
    blocked_until TIMESTAMPTZ NOT NULL DEFAULT to_timestamp(0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Seed default redeem code (BHARATH162907 SHA-256 hash) & status
INSERT INTO public.redeem_config (id, code_hash, code_label)
VALUES ('contractor_unlock', 'cb2c60d7d5a7911d2acf1c2370860489d1c4071edf4e0098e248b22d4f301409', 'BH***07')
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.redeem_status (id, enabled, max_uses, used_count)
VALUES ('contractor_unlock', TRUE, 0, 0)
ON CONFLICT (id) DO NOTHING;

INSERT INTO public.payment_config (id, qr_image_data_uri, upi_vpa, amount_inr, duration_days)
VALUES ('contractor_unlock', '', '', 49, 90)
ON CONFLICT (id) DO NOTHING;

-- Support tickets, reports, blocked users
CREATE TABLE IF NOT EXISTS public.support_tickets (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    user_id TEXT NOT NULL,
    user_name TEXT NOT NULL DEFAULT '',
    user_email TEXT NOT NULL DEFAULT '',
    mobile_number TEXT NOT NULL DEFAULT '',
    question TEXT NOT NULL,
    ai_summary TEXT NOT NULL DEFAULT '',
    screenshot_uri TEXT NOT NULL DEFAULT '',
    urgent BOOLEAN NOT NULL DEFAULT FALSE,
    status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    admin_reply TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.user_reports (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    reporter_id TEXT NOT NULL,
    reported_user_id TEXT NOT NULL,
    reported_name TEXT NOT NULL DEFAULT '',
    reason TEXT NOT NULL DEFAULT '',
    details TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.blocked_users (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    blocker_id TEXT NOT NULL,
    blocked_user_id TEXT NOT NULL,
    blocked_name TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Guest "Post Your Problem" + Media + Labour "Solve Requests"
CREATE TABLE IF NOT EXISTS public.problem_posts (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    guest_id TEXT NOT NULL,
    guest_name TEXT NOT NULL DEFAULT '',
    guest_phone TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL,
    description TEXT NOT NULL,
    category TEXT NOT NULL DEFAULT 'Plumbing',
    location TEXT NOT NULL DEFAULT '',
    urgency TEXT NOT NULL DEFAULT 'NORMAL' CHECK (urgency IN ('NORMAL', 'URGENT')),
    status TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'REQUESTED', 'IN_PROGRESS', 'SOLVED')),
    media_count INT NOT NULL DEFAULT 0 CHECK (media_count BETWEEN 0 AND 5),
    cover_media_uri TEXT NOT NULL DEFAULT '',
    cover_media_type TEXT NOT NULL DEFAULT '',
    request_count INT NOT NULL DEFAULT 0,
    accepted_labour_id TEXT NOT NULL DEFAULT '',
    accepted_labour_name TEXT NOT NULL DEFAULT '',
    accepted_labour_phone TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.post_media (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    post_id TEXT NOT NULL REFERENCES public.problem_posts(id) ON DELETE CASCADE,
    owner_id TEXT NOT NULL,
    media_type TEXT NOT NULL CHECK (media_type IN ('IMAGE', 'VIDEO')),
    mime_type TEXT NOT NULL,
    file_name TEXT NOT NULL DEFAULT '',
    size_bytes INT NOT NULL DEFAULT 0,
    order_index INT NOT NULL DEFAULT 0 CHECK (order_index BETWEEN 0 AND 4),
    data_uri TEXT NOT NULL,
    thumbnail_data_uri TEXT NOT NULL DEFAULT '',
    duration_ms BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_post_media_post_id ON public.post_media(post_id);

CREATE TABLE IF NOT EXISTS public.solve_requests (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    post_id TEXT NOT NULL REFERENCES public.problem_posts(id) ON DELETE CASCADE,
    post_title TEXT NOT NULL DEFAULT '',
    post_category TEXT NOT NULL DEFAULT '',
    post_location TEXT NOT NULL DEFAULT '',
    guest_id TEXT NOT NULL,
    guest_name TEXT NOT NULL DEFAULT '',
    guest_phone TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    labour_phone TEXT NOT NULL DEFAULT '',
    labour_occupation TEXT NOT NULL DEFAULT '',
    message TEXT NOT NULL DEFAULT '',
    estimated_price TEXT NOT NULL DEFAULT '',
    estimated_time TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED')),
    participant_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    dismissed_by_uids TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_solve_requests_participants ON public.solve_requests USING GIN(participant_uids);

-- Contractor work posts, job join requests, and transactions
CREATE TABLE IF NOT EXISTS public.work_posts (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    contractor_id TEXT NOT NULL,
    contractor_name TEXT NOT NULL DEFAULT '',
    contractor_phone TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    work_type TEXT NOT NULL DEFAULT 'General Construction',
    description TEXT NOT NULL DEFAULT '',
    location TEXT NOT NULL DEFAULT '',
    site_photos TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    daily_wage INT NOT NULL DEFAULT 0,
    workers_needed INT NOT NULL DEFAULT 1,
    start_date TEXT NOT NULL DEFAULT '',
    duration_days INT NOT NULL DEFAULT 1,
    working_hours TEXT NOT NULL DEFAULT '8 hours',
    safety_facilities TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    status TEXT NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.job_join_requests (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    post_id TEXT NOT NULL,
    post_title TEXT NOT NULL DEFAULT '',
    labour_id TEXT NOT NULL,
    labour_name TEXT NOT NULL DEFAULT '',
    labour_phone TEXT NOT NULL DEFAULT '',
    contractor_id TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.platform_transactions (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    transaction_id TEXT NOT NULL DEFAULT '',
    payer_id TEXT NOT NULL,
    payer_name TEXT NOT NULL DEFAULT '',
    receiver_id TEXT NOT NULL,
    receiver_name TEXT NOT NULL DEFAULT '',
    job_id TEXT NOT NULL DEFAULT '',
    job_title TEXT NOT NULL DEFAULT '',
    amount INT NOT NULL DEFAULT 0,
    method TEXT NOT NULL DEFAULT 'ONLINE',
    status TEXT NOT NULL DEFAULT 'SUCCESS',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- -----------------------------------------------------------------------------
-- 2. HELPER SECURITY FUNCTIONS
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.is_admin()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT COALESCE(lower(auth.jwt() ->> 'email') = 'bharathsbharath0007@gmail.com', FALSE);
$$;

CREATE OR REPLACE FUNCTION public.is_subscribed_contractor()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.id = auth.uid()::TEXT
          AND u.role = 'CONTRACTOR'
          AND u.contractor_unlocked = TRUE
          AND u.contractor_unlocked_at IS NOT NULL
          AND now() < u.contractor_unlocked_at + make_interval(days => GREATEST(1, LEAST(u.contractor_duration_days, 365)))
    );
$$;

CREATE OR REPLACE FUNCTION public.has_accepted_offer(
    p_hire_id TEXT,
    p_contractor_id TEXT,
    p_labour_id TEXT,
    p_labour_owner_uid TEXT
)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.hire_requests h
        WHERE h.id = p_hire_id
          AND h.contractor_id = p_contractor_id
          AND h.labour_id = p_labour_id
          AND h.labour_owner_uid = p_labour_owner_uid
          AND h.status IN ('ACCEPTED', 'COMPLETED')
    );
$$;

-- -----------------------------------------------------------------------------
-- 3. SERVER-SIDE AUTHORITATIVE RPC FUNCTIONS
-- -----------------------------------------------------------------------------

-- Authoritative server timestamp in epoch ms (immune to phone date/time changes)
CREATE OR REPLACE FUNCTION public.get_server_time_ms()
RETURNS BIGINT
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT (EXTRACT(EPOCH FROM now()) * 1000)::BIGINT;
$$;

-- Lock expired contractor account cleanly on server without touching user data
CREATE OR REPLACE FUNCTION public.lock_expired_contractor_account()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
    UPDATE public.users
    SET contractor_unlocked = FALSE,
        server_clock_at = now(),
        updated_at = now()
    WHERE id = v_uid
      AND contractor_unlocked = TRUE
      AND contractor_unlocked_at IS NOT NULL
      AND now() >= contractor_unlocked_at + make_interval(days => GREATEST(1, LEAST(contractor_duration_days, 365)));
END;
$$;

-- Atomic ₹49 UPI Transaction ID submission (blocks reused UTRs permanently!)
CREATE OR REPLACE FUNCTION public.submit_upi_payment_unlock(
    p_utr TEXT,
    p_user_name TEXT,
    p_user_email TEXT,
    p_mobile_number TEXT
)
RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_clean_utr TEXT := upper(regexp_replace(trim(COALESCE(p_utr, '')), '[\s-]+', '', 'g'));
    v_req_id TEXT := gen_random_uuid()::TEXT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
    IF v_clean_utr !~ '^[A-Z0-9]{10,35}$' THEN
        RAISE EXCEPTION 'Enter a valid UPI Transaction ID / 12-digit UTR number.';
    END IF;

    BEGIN
        INSERT INTO public.utr_claims (utr, user_id, request_id)
        VALUES (v_clean_utr, v_uid, v_req_id);
    EXCEPTION WHEN unique_violation THEN
        RAISE EXCEPTION 'This UPI Transaction ID was already used. Reused transaction IDs are blocked.';
    END;

    INSERT INTO public.payment_unlock_requests (
        id, user_id, user_name, user_email, mobile_number,
        amount, upi_number, payee_name, utr, status
    ) VALUES (
        v_req_id, v_uid, COALESCE(p_user_name, ''), COALESCE(p_user_email, ''),
        COALESCE(p_mobile_number, ''), 49, '', '', v_clean_utr, 'PENDING'
    );

    RETURN v_req_id;
END;
$$;

-- Admin-only payment approval (unlocks Contractor for 3 months / 90 days) or rejection
CREATE OR REPLACE FUNCTION public.review_payment_unlock(
    p_request_id TEXT,
    p_approve BOOLEAN,
    p_rejection_reason TEXT DEFAULT ''
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_target_uid TEXT;
    v_admin_email TEXT := COALESCE(auth.jwt() ->> 'email', 'admin');
BEGIN
    IF NOT public.is_admin() THEN
        RAISE EXCEPTION 'Admin access required';
    END IF;

    SELECT user_id INTO v_target_uid
    FROM public.payment_unlock_requests
    WHERE id = p_request_id;

    IF v_target_uid IS NULL THEN
        RAISE EXCEPTION 'Payment request not found';
    END IF;

    UPDATE public.payment_unlock_requests
    SET status = CASE WHEN p_approve THEN 'APPROVED' ELSE 'REJECTED' END,
        rejection_reason = CASE WHEN p_approve THEN '' ELSE COALESCE(NULLIF(trim(p_rejection_reason), ''), 'Payment not received. Please check your UPI transaction ID.') END,
        reviewed_by = v_admin_email,
        reviewed_at = now(),
        updated_at = now()
    WHERE id = p_request_id;

    IF p_approve THEN
        UPDATE public.users
        SET contractor_unlocked = TRUE,
            contractor_unlocked_at = now(),
            contractor_duration_days = 90,
            contractor_unlock_method = 'UPI',
            server_clock_at = now(),
            updated_at = now()
        WHERE id = v_target_uid;
    END IF;
END;
$$;

-- Server-only Redeem Code verification (once per user, usage limit, expiry, 3-attempt rate limit)
CREATE OR REPLACE FUNCTION public.redeem_contractor_code(
    p_code_hash TEXT,
    p_code_label TEXT,
    p_user_name TEXT,
    p_user_email TEXT,
    p_mobile_number TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_expected_hash TEXT;
    v_status RECORD;
    v_rl RECORD;
    v_next_failed INT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;

    -- 1. Check rate limit
    SELECT * INTO v_rl FROM public.redeem_rate_limits WHERE user_id = v_uid;
    IF FOUND AND v_rl.blocked_until > now() THEN
        RAISE EXCEPTION 'Too many wrong attempts. Please wait 2 minutes before trying again.';
    END IF;

    -- 2. Check once-per-user
    IF EXISTS (SELECT 1 FROM public.redeem_redemptions WHERE user_id = v_uid) THEN
        RAISE EXCEPTION 'You have already used a redeem code on this account.';
    END IF;

    -- 3. Check redeem_status (enabled, expiry, max_uses)
    SELECT * INTO v_status FROM public.redeem_status WHERE id = 'contractor_unlock' FOR UPDATE;
    IF NOT FOUND OR NOT v_status.enabled THEN
        RAISE EXCEPTION 'This redeem code is currently disabled.';
    END IF;
    IF v_status.expires_at IS NOT NULL AND now() > v_status.expires_at THEN
        RAISE EXCEPTION 'This redeem code has expired.';
    END IF;
    IF v_status.max_uses > 0 AND v_status.used_count >= v_status.max_uses THEN
        RAISE EXCEPTION 'Redeem code usage limit has been reached.';
    END IF;

    -- 4. Verify SHA-256 hash against server-only redeem_config
    SELECT code_hash INTO v_expected_hash FROM public.redeem_config WHERE id = 'contractor_unlock';
    IF v_expected_hash IS NULL OR lower(trim(p_code_hash)) <> lower(v_expected_hash) THEN
        v_next_failed := CASE WHEN v_rl.failed_count IS NULL OR (v_rl.blocked_until IS NOT NULL AND v_rl.blocked_until <= now() AND v_rl.failed_count >= 3) THEN 1 ELSE v_rl.failed_count + 1 END;
        INSERT INTO public.redeem_rate_limits (id, user_id, failed_count, last_failed_at, blocked_until, updated_at)
        VALUES (
            v_uid, v_uid, v_next_failed, now(),
            CASE WHEN v_next_failed >= 3 THEN now() + interval '120 seconds' ELSE to_timestamp(0) END,
            now()
        )
        ON CONFLICT (user_id) DO UPDATE SET
            failed_count = EXCLUDED.failed_count,
            last_failed_at = now(),
            blocked_until = EXCLUDED.blocked_until,
            updated_at = now();
        IF v_next_failed >= 3 THEN
            RAISE EXCEPTION 'Invalid code. Too many failed attempts — please wait 2 minutes.';
        ELSE
            RAISE EXCEPTION 'Invalid redeem code (% attempt(s) left).', (3 - v_next_failed);
        END IF;
    END IF;

    -- 5. Atomic unlock for 3 months (90 days)
    INSERT INTO public.redeem_redemptions (id, user_id, user_name, user_email, mobile_number, code_hash, code_label)
    VALUES (v_uid, v_uid, COALESCE(p_user_name, ''), COALESCE(p_user_email, ''), COALESCE(p_mobile_number, ''), lower(trim(p_code_hash)), COALESCE(p_code_label, ''));

    UPDATE public.redeem_status
    SET used_count = used_count + 1, updated_at = now()
    WHERE id = 'contractor_unlock';

    UPDATE public.users
    SET contractor_unlocked = TRUE,
        contractor_unlocked_at = now(),
        contractor_duration_days = 90,
        contractor_unlock_method = 'REDEEM',
        role = 'CONTRACTOR',
        server_clock_at = now(),
        updated_at = now()
    WHERE id = v_uid;
END;
$$;

-- Admin-only update of redeem code settings
CREATE OR REPLACE FUNCTION public.admin_update_redeem_settings(
    p_new_code_hash TEXT,
    p_new_code_label TEXT,
    p_enabled BOOLEAN,
    p_max_uses INT,
    p_expires_at TIMESTAMPTZ DEFAULT NULL
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF NOT public.is_admin() THEN RAISE EXCEPTION 'Admin access required'; END IF;

    IF p_new_code_hash IS NOT NULL AND char_length(trim(p_new_code_hash)) = 64 THEN
        INSERT INTO public.redeem_config (id, code_hash, code_label, updated_at)
        VALUES ('contractor_unlock', lower(trim(p_new_code_hash)), COALESCE(p_new_code_label, ''), now())
        ON CONFLICT (id) DO UPDATE SET
            code_hash = EXCLUDED.code_hash,
            code_label = EXCLUDED.code_label,
            updated_at = now();
    END IF;

    INSERT INTO public.redeem_status (id, enabled, max_uses, used_count, expires_at, updated_at)
    VALUES ('contractor_unlock', p_enabled, GREATEST(0, p_max_uses), 0, p_expires_at, now())
    ON CONFLICT (id) DO UPDATE SET
        enabled = EXCLUDED.enabled,
        max_uses = EXCLUDED.max_uses,
        expires_at = EXCLUDED.expires_at,
        updated_at = now();
END;
$$;

-- Atomic 1-5 star rating submission (once per completed job) + updates labour_profiles average
CREATE OR REPLACE FUNCTION public.submit_worker_rating(
    p_hire_id TEXT,
    p_labour_id TEXT,
    p_labour_owner_uid TEXT,
    p_contractor_name TEXT,
    p_stars INT,
    p_comment TEXT DEFAULT ''
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_stars INT := LEAST(5, GREATEST(1, p_stars));
    v_avg DOUBLE PRECISION;
    v_cnt INT;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.hire_requests
        WHERE id = p_hire_id AND contractor_id = v_uid AND status = 'COMPLETED'
    ) THEN
        RAISE EXCEPTION 'You can rate only after the job is marked COMPLETED.';
    END IF;

    INSERT INTO public.worker_ratings (id, hire_id, contractor_id, contractor_name, labour_id, labour_owner_uid, stars, comment)
    VALUES (p_hire_id, p_hire_id, v_uid, COALESCE(p_contractor_name, ''), p_labour_id, p_labour_owner_uid, v_stars, COALESCE(p_comment, ''));

    UPDATE public.hire_requests
    SET rated = TRUE, updated_at = now()
    WHERE id = p_hire_id;

    SELECT ROUND(AVG(stars)::NUMERIC, 1)::DOUBLE PRECISION, COUNT(*)::INT
    INTO v_avg, v_cnt
    FROM public.worker_ratings
    WHERE labour_id = p_labour_id;

    UPDATE public.labour_profiles
    SET rating = COALESCE(v_avg, v_stars),
        rating_count = COALESCE(v_cnt, 1),
        last_rated_hire_id = p_hire_id,
        updated_at = now()
    WHERE id = p_labour_id;
END;
$$;

-- Atomic attendance update + immutable edit log (enforces active contractor + accepted offer)
CREATE OR REPLACE FUNCTION public.mark_attendance_with_log(
    p_attendance_id TEXT,
    p_hire_id TEXT,
    p_labour_id TEXT,
    p_labour_owner_uid TEXT,
    p_labour_name TEXT,
    p_contractor_name TEXT,
    p_site_name TEXT,
    p_year_month TEXT,
    p_daily_wage INT,
    p_overtime_rate INT,
    p_day_key TEXT,
    p_new_status TEXT,
    p_new_overtime DOUBLE PRECISION
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_old_status TEXT := 'UNMARKED';
    v_old_ot DOUBLE PRECISION := 0.0;
    v_existing RECORD;
    v_new_statuses JSONB;
    v_new_overtimes JSONB;
BEGIN
    IF v_uid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;
    IF NOT public.is_subscribed_contractor() THEN
        RAISE EXCEPTION 'Unlock Contractor access to edit worker attendance.';
    END IF;
    IF NOT public.has_accepted_offer(p_hire_id, v_uid, p_labour_id, p_labour_owner_uid) THEN
        RAISE EXCEPTION 'You can edit attendance only for labourers who accepted your work offer.';
    END IF;

    SELECT * INTO v_existing FROM public.attendance WHERE id = p_attendance_id;
    IF FOUND THEN
        v_old_status := COALESCE(v_existing.day_statuses ->> p_day_key, 'UNMARKED');
        v_old_ot := COALESCE((v_existing.day_overtime ->> p_day_key)::DOUBLE PRECISION, 0.0);
        v_new_statuses := v_existing.day_statuses || jsonb_build_object(p_day_key, p_new_status);
        v_new_overtimes := CASE WHEN p_new_overtime > 0 THEN v_existing.day_overtime || jsonb_build_object(p_day_key, p_new_overtime) ELSE v_existing.day_overtime - p_day_key END;

        UPDATE public.attendance
        SET hire_id = p_hire_id,
            daily_wage = p_daily_wage,
            overtime_rate = p_overtime_rate,
            day_statuses = v_new_statuses,
            day_overtime = v_new_overtimes,
            updated_at = now()
        WHERE id = p_attendance_id;
    ELSE
        v_new_statuses := jsonb_build_object(p_day_key, p_new_status);
        v_new_overtimes := CASE WHEN p_new_overtime > 0 THEN jsonb_build_object(p_day_key, p_new_overtime) ELSE '{}'::JSONB END;
        INSERT INTO public.attendance (
            id, hire_id, labour_id, labour_owner_uid, labour_name,
            contractor_id, contractor_name, site_name, year_month,
            daily_wage, overtime_rate, day_statuses, day_overtime, participant_uids
        ) VALUES (
            p_attendance_id, p_hire_id, p_labour_id, p_labour_owner_uid, p_labour_name,
            v_uid, p_contractor_name, p_site_name, p_year_month,
            p_daily_wage, p_overtime_rate, v_new_statuses, v_new_overtimes, ARRAY[v_uid, p_labour_owner_uid]
        );
    END IF;

    INSERT INTO public.attendance_logs (
        attendance_id, hire_id, contractor_id, contractor_name,
        labour_id, labour_owner_uid, labour_name, year_month, day_key,
        old_status, new_status, old_overtime, new_overtime,
        editor_uid, editor_name, participant_uids
    ) VALUES (
        p_attendance_id, p_hire_id, v_uid, p_contractor_name,
        p_labour_id, p_labour_owner_uid, p_labour_name, p_year_month, p_day_key,
        v_old_status, p_new_status, v_old_ot, p_new_overtime,
        v_uid, p_contractor_name, ARRAY[v_uid, p_labour_owner_uid]
    );
END;
$$;

-- Permanent full account deletion across ALL tables + auth.users so re-register creates brand-new empty account
CREATE OR REPLACE FUNCTION public.delete_my_account()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_uuid UUID := auth.uid();
BEGIN
    IF v_uuid IS NULL THEN RAISE EXCEPTION 'Not authenticated'; END IF;

    DELETE FROM public.post_media WHERE owner_id = v_uid OR post_id IN (SELECT id FROM public.problem_posts WHERE guest_id = v_uid);
    DELETE FROM public.solve_requests WHERE v_uid = ANY(participant_uids) OR guest_id = v_uid OR labour_id = v_uid;
    DELETE FROM public.problem_posts WHERE guest_id = v_uid;
    DELETE FROM public.worker_ratings WHERE labour_owner_uid = v_uid OR contractor_id = v_uid;
    DELETE FROM public.offer_addresses WHERE sender_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.attendance_logs WHERE v_uid = ANY(participant_uids) OR contractor_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.attendance WHERE v_uid = ANY(participant_uids) OR contractor_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.salary_records WHERE v_uid = ANY(participant_uids) OR contractor_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.hire_requests WHERE v_uid = ANY(participant_uids) OR contractor_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.contact_requests WHERE v_uid = ANY(participant_uids) OR contractor_id = v_uid OR labour_owner_uid = v_uid;
    DELETE FROM public.job_join_requests WHERE labour_id = v_uid OR contractor_id = v_uid;
    DELETE FROM public.work_posts WHERE contractor_id = v_uid;
    DELETE FROM public.platform_transactions WHERE payer_id = v_uid OR receiver_id = v_uid;
    DELETE FROM public.support_tickets WHERE user_id = v_uid;
    DELETE FROM public.user_reports WHERE reporter_id = v_uid;
    DELETE FROM public.blocked_users WHERE blocker_id = v_uid;
    DELETE FROM public.payment_unlock_requests WHERE user_id = v_uid;
    DELETE FROM public.redeem_redemptions WHERE user_id = v_uid;
    DELETE FROM public.redeem_rate_limits WHERE user_id = v_uid;
    DELETE FROM public.payment_details WHERE user_id = v_uid;
    DELETE FROM public.labour_profiles WHERE user_id = v_uid;
    DELETE FROM public.users WHERE id = v_uid;

    -- Permanently delete Supabase Auth account so re-signup/re-login starts brand-new & empty
    DELETE FROM auth.users WHERE id = v_uuid;
END;
$$;

-- -----------------------------------------------------------------------------
-- 4. ROW LEVEL SECURITY (RLS) POLICIES ON ALL TABLES
-- -----------------------------------------------------------------------------

ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.labour_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payment_details ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.contact_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.hire_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.offer_addresses ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_ratings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.attendance ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.attendance_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.salary_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.utr_claims ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payment_unlock_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payment_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.redeem_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.redeem_status ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.redeem_redemptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.redeem_rate_limits ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.support_tickets ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.blocked_users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.problem_posts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.post_media ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.solve_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.work_posts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.job_join_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.platform_transactions ENABLE ROW LEVEL SECURITY;

-- users
DROP POLICY IF EXISTS users_select ON public.users;
CREATE POLICY users_select ON public.users FOR SELECT TO authenticated
    USING (id = auth.uid()::TEXT OR public.is_admin());
DROP POLICY IF EXISTS users_insert ON public.users;
CREATE POLICY users_insert ON public.users FOR INSERT TO authenticated
    WITH CHECK (id = auth.uid()::TEXT AND user_id = auth.uid()::TEXT AND contractor_unlocked = FALSE);
DROP POLICY IF EXISTS users_update ON public.users;
CREATE POLICY users_update ON public.users FOR UPDATE TO authenticated
    USING (id = auth.uid()::TEXT OR public.is_admin())
    WITH CHECK (
        public.is_admin()
        OR (
            id = auth.uid()::TEXT
            AND user_id = auth.uid()::TEXT
            -- Non-admin cannot self-unlock contractor_unlocked directly (must use server RPC!)
            AND (contractor_unlocked = FALSE OR contractor_unlocked = (SELECT u.contractor_unlocked FROM public.users u WHERE u.id = auth.uid()::TEXT))
        )
    );
DROP POLICY IF EXISTS users_delete ON public.users;
CREATE POLICY users_delete ON public.users FOR DELETE TO authenticated
    USING (id = auth.uid()::TEXT);

-- labour_profiles
DROP POLICY IF EXISTS labour_profiles_select ON public.labour_profiles;
CREATE POLICY labour_profiles_select ON public.labour_profiles FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR consent_visible = TRUE);
DROP POLICY IF EXISTS labour_profiles_insert ON public.labour_profiles;
CREATE POLICY labour_profiles_insert ON public.labour_profiles FOR INSERT TO authenticated
    WITH CHECK (user_id = auth.uid()::TEXT AND sample_record = FALSE AND age >= 18);
DROP POLICY IF EXISTS labour_profiles_update ON public.labour_profiles;
CREATE POLICY labour_profiles_update ON public.labour_profiles FOR UPDATE TO authenticated
    USING (user_id = auth.uid()::TEXT)
    WITH CHECK (user_id = auth.uid()::TEXT AND sample_record = FALSE AND age >= 18);
DROP POLICY IF EXISTS labour_profiles_delete ON public.labour_profiles;
CREATE POLICY labour_profiles_delete ON public.labour_profiles FOR DELETE TO authenticated
    USING (user_id = auth.uid()::TEXT);

-- payment_details (strictly own OR actively unlocked contractor with consent)
DROP POLICY IF EXISTS payment_details_select ON public.payment_details;
CREATE POLICY payment_details_select ON public.payment_details FOR SELECT TO authenticated
    USING (
        user_id = auth.uid()::TEXT
        OR (consent_subscribed_contact = TRUE AND public.is_subscribed_contractor())
    );
DROP POLICY IF EXISTS payment_details_write ON public.payment_details;
CREATE POLICY payment_details_write ON public.payment_details FOR ALL TO authenticated
    USING (user_id = auth.uid()::TEXT)
    WITH CHECK (user_id = auth.uid()::TEXT);

-- contact_requests
DROP POLICY IF EXISTS contact_requests_all ON public.contact_requests;
CREATE POLICY contact_requests_all ON public.contact_requests FOR ALL TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids))
    WITH CHECK (auth.uid()::TEXT = ANY(participant_uids));

-- hire_requests
DROP POLICY IF EXISTS hire_requests_all ON public.hire_requests;
CREATE POLICY hire_requests_all ON public.hire_requests FOR ALL TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids))
    WITH CHECK (auth.uid()::TEXT = ANY(participant_uids));

-- offer_addresses (labourer can read ONLY after hire_requests status is ACCEPTED/COMPLETED)
DROP POLICY IF EXISTS offer_addresses_select ON public.offer_addresses;
CREATE POLICY offer_addresses_select ON public.offer_addresses FOR SELECT TO authenticated
    USING (
        sender_id = auth.uid()::TEXT
        OR (
            labour_owner_uid = auth.uid()::TEXT
            AND EXISTS (
                SELECT 1 FROM public.hire_requests h
                WHERE h.id = hire_id AND h.status IN ('ACCEPTED', 'COMPLETED')
            )
        )
    );
DROP POLICY IF EXISTS offer_addresses_insert ON public.offer_addresses;
CREATE POLICY offer_addresses_insert ON public.offer_addresses FOR INSERT TO authenticated
    WITH CHECK (sender_id = auth.uid()::TEXT);
DROP POLICY IF EXISTS offer_addresses_delete ON public.offer_addresses;
CREATE POLICY offer_addresses_delete ON public.offer_addresses FOR DELETE TO authenticated
    USING (sender_id = auth.uid()::TEXT OR labour_owner_uid = auth.uid()::TEXT);

-- worker_ratings
DROP POLICY IF EXISTS worker_ratings_select ON public.worker_ratings;
CREATE POLICY worker_ratings_select ON public.worker_ratings FOR SELECT TO authenticated
    USING (TRUE);
DROP POLICY IF EXISTS worker_ratings_delete ON public.worker_ratings;
CREATE POLICY worker_ratings_delete ON public.worker_ratings FOR DELETE TO authenticated
    USING (contractor_id = auth.uid()::TEXT OR labour_owner_uid = auth.uid()::TEXT);

-- attendance (writes go through mark_attendance_with_log RPC; self check-in allowed for own sheet)
DROP POLICY IF EXISTS attendance_select ON public.attendance;
CREATE POLICY attendance_select ON public.attendance FOR SELECT TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids));
DROP POLICY IF EXISTS attendance_self_checkin ON public.attendance;
CREATE POLICY attendance_self_checkin ON public.attendance FOR ALL TO authenticated
    USING (labour_owner_uid = auth.uid()::TEXT AND contractor_id = auth.uid()::TEXT)
    WITH CHECK (labour_owner_uid = auth.uid()::TEXT AND contractor_id = auth.uid()::TEXT);

-- attendance_logs (read/dismiss by participants; creation strictly via RPC)
DROP POLICY IF EXISTS attendance_logs_select ON public.attendance_logs;
CREATE POLICY attendance_logs_select ON public.attendance_logs FOR SELECT TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids));
DROP POLICY IF EXISTS attendance_logs_dismiss ON public.attendance_logs;
CREATE POLICY attendance_logs_dismiss ON public.attendance_logs FOR UPDATE TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids))
    WITH CHECK (auth.uid()::TEXT = ANY(participant_uids));

-- salary_records
DROP POLICY IF EXISTS salary_records_all ON public.salary_records;
CREATE POLICY salary_records_all ON public.salary_records FOR ALL TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids))
    WITH CHECK (auth.uid()::TEXT = ANY(participant_uids));

-- payment_unlock_requests (creation/review via RPCs)
DROP POLICY IF EXISTS payment_unlock_select ON public.payment_unlock_requests;
CREATE POLICY payment_unlock_select ON public.payment_unlock_requests FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());

-- utr_claims (read by admin only; writes strictly via submit_upi_payment_unlock RPC)
DROP POLICY IF EXISTS utr_claims_select ON public.utr_claims;
CREATE POLICY utr_claims_select ON public.utr_claims FOR SELECT TO authenticated
    USING (public.is_admin());

-- payment_config
DROP POLICY IF EXISTS payment_config_select ON public.payment_config;
CREATE POLICY payment_config_select ON public.payment_config FOR SELECT TO authenticated
    USING (TRUE);
DROP POLICY IF EXISTS payment_config_admin_write ON public.payment_config;
CREATE POLICY payment_config_admin_write ON public.payment_config FOR ALL TO authenticated
    USING (public.is_admin())
    WITH CHECK (public.is_admin());

-- redeem_config (strictly admin read only; verification happens inside redeem_contractor_code RPC)
DROP POLICY IF EXISTS redeem_config_admin ON public.redeem_config;
CREATE POLICY redeem_config_admin ON public.redeem_config FOR SELECT TO authenticated
    USING (public.is_admin());

-- redeem_status
DROP POLICY IF EXISTS redeem_status_select ON public.redeem_status;
CREATE POLICY redeem_status_select ON public.redeem_status FOR SELECT TO authenticated
    USING (TRUE);

-- redeem_redemptions
DROP POLICY IF EXISTS redeem_redemptions_select ON public.redeem_redemptions;
CREATE POLICY redeem_redemptions_select ON public.redeem_redemptions FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());

-- redeem_rate_limits
DROP POLICY IF EXISTS redeem_rate_limits_select ON public.redeem_rate_limits;
CREATE POLICY redeem_rate_limits_select ON public.redeem_rate_limits FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());

-- support_tickets
DROP POLICY IF EXISTS support_tickets_select ON public.support_tickets;
CREATE POLICY support_tickets_select ON public.support_tickets FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());
DROP POLICY IF EXISTS support_tickets_insert ON public.support_tickets;
CREATE POLICY support_tickets_insert ON public.support_tickets FOR INSERT TO authenticated
    WITH CHECK (user_id = auth.uid()::TEXT AND status = 'OPEN');
DROP POLICY IF EXISTS support_tickets_admin_update ON public.support_tickets;
CREATE POLICY support_tickets_admin_update ON public.support_tickets FOR UPDATE TO authenticated
    USING (public.is_admin())
    WITH CHECK (public.is_admin());

-- user_reports & blocked_users
DROP POLICY IF EXISTS user_reports_insert ON public.user_reports;
CREATE POLICY user_reports_insert ON public.user_reports FOR INSERT TO authenticated
    WITH CHECK (reporter_id = auth.uid()::TEXT);
DROP POLICY IF EXISTS user_reports_select ON public.user_reports;
CREATE POLICY user_reports_select ON public.user_reports FOR SELECT TO authenticated
    USING (reporter_id = auth.uid()::TEXT OR public.is_admin());

DROP POLICY IF EXISTS blocked_users_all ON public.blocked_users;
CREATE POLICY blocked_users_all ON public.blocked_users FOR ALL TO authenticated
    USING (blocker_id = auth.uid()::TEXT)
    WITH CHECK (blocker_id = auth.uid()::TEXT);

-- problem_posts, post_media, solve_requests
DROP POLICY IF EXISTS problem_posts_select ON public.problem_posts;
CREATE POLICY problem_posts_select ON public.problem_posts FOR SELECT TO authenticated
    USING (TRUE);
DROP POLICY IF EXISTS problem_posts_insert ON public.problem_posts;
CREATE POLICY problem_posts_insert ON public.problem_posts FOR INSERT TO authenticated
    WITH CHECK (guest_id = auth.uid()::TEXT);
DROP POLICY IF EXISTS problem_posts_update ON public.problem_posts;
CREATE POLICY problem_posts_update ON public.problem_posts FOR UPDATE TO authenticated
    USING (guest_id = auth.uid()::TEXT OR status IN ('OPEN', 'REQUESTED'))
    WITH CHECK (guest_id = auth.uid()::TEXT OR status = 'REQUESTED');
DROP POLICY IF EXISTS problem_posts_delete ON public.problem_posts;
CREATE POLICY problem_posts_delete ON public.problem_posts FOR DELETE TO authenticated
    USING (guest_id = auth.uid()::TEXT);

DROP POLICY IF EXISTS post_media_select ON public.post_media;
CREATE POLICY post_media_select ON public.post_media FOR SELECT TO authenticated
    USING (TRUE);
DROP POLICY IF EXISTS post_media_write ON public.post_media;
CREATE POLICY post_media_write ON public.post_media FOR ALL TO authenticated
    USING (owner_id = auth.uid()::TEXT)
    WITH CHECK (owner_id = auth.uid()::TEXT);

DROP POLICY IF EXISTS solve_requests_all ON public.solve_requests;
CREATE POLICY solve_requests_all ON public.solve_requests FOR ALL TO authenticated
    USING (auth.uid()::TEXT = ANY(participant_uids))
    WITH CHECK (auth.uid()::TEXT = ANY(participant_uids));

-- work_posts, job_join_requests, platform_transactions
DROP POLICY IF EXISTS work_posts_select ON public.work_posts;
CREATE POLICY work_posts_select ON public.work_posts FOR SELECT TO authenticated
    USING (TRUE);
DROP POLICY IF EXISTS work_posts_write ON public.work_posts;
CREATE POLICY work_posts_write ON public.work_posts FOR ALL TO authenticated
    USING (contractor_id = auth.uid()::TEXT)
    WITH CHECK (contractor_id = auth.uid()::TEXT);

DROP POLICY IF EXISTS job_join_requests_all ON public.job_join_requests;
CREATE POLICY job_join_requests_all ON public.job_join_requests FOR ALL TO authenticated
    USING (labour_id = auth.uid()::TEXT OR contractor_id = auth.uid()::TEXT)
    WITH CHECK (labour_id = auth.uid()::TEXT OR contractor_id = auth.uid()::TEXT);

DROP POLICY IF EXISTS platform_transactions_all ON public.platform_transactions;
CREATE POLICY platform_transactions_all ON public.platform_transactions FOR ALL TO authenticated
    USING (payer_id = auth.uid()::TEXT OR receiver_id = auth.uid()::TEXT)
    WITH CHECK (payer_id = auth.uid()::TEXT OR receiver_id = auth.uid()::TEXT);

-- -----------------------------------------------------------------------------
-- 5. LIVE REMOTE CONFIG & IN-APP UPDATE CONTROL (Google Play compliant)
-- -----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.app_remote_config (
    id TEXT PRIMARY KEY DEFAULT 'default',
    latest_version_code INT NOT NULL DEFAULT 1,
    latest_version_name TEXT NOT NULL DEFAULT '1.0',
    min_supported_version_code INT NOT NULL DEFAULT 1,
    force_update BOOLEAN NOT NULL DEFAULT FALSE,
    update_title TEXT NOT NULL DEFAULT 'New Mitr update available',
    update_notes TEXT NOT NULL DEFAULT 'Bug fixes, speed improvements, and new features.',
    maintenance_mode BOOLEAN NOT NULL DEFAULT FALSE,
    maintenance_message TEXT NOT NULL DEFAULT 'Mitr is undergoing quick maintenance. Please check back shortly.',
    announcement_banner TEXT NOT NULL DEFAULT '',
    announcement_active BOOLEAN NOT NULL DEFAULT FALSE,
    enable_problem_posting BOOLEAN NOT NULL DEFAULT TRUE,
    enable_lucky_ai BOOLEAN NOT NULL DEFAULT TRUE,
    enable_contractor_unlock BOOLEAN NOT NULL DEFAULT TRUE,
    play_store_url TEXT NOT NULL DEFAULT '',
    updated_by TEXT NOT NULL DEFAULT '',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO public.app_remote_config (id)
VALUES ('default')
ON CONFLICT (id) DO NOTHING;

ALTER TABLE public.app_remote_config ENABLE ROW LEVEL SECURITY;

-- Public read so users see maintenance notices / required updates even before sign-in
DROP POLICY IF EXISTS app_remote_config_read ON public.app_remote_config;
CREATE POLICY app_remote_config_read ON public.app_remote_config
    FOR SELECT TO anon, authenticated
    USING (TRUE);

-- Admin-only write access
DROP POLICY IF EXISTS app_remote_config_admin_write ON public.app_remote_config;
CREATE POLICY app_remote_config_admin_write ON public.app_remote_config
    FOR ALL TO authenticated
    USING (public.is_admin())
    WITH CHECK (public.is_admin());

-- Server-validated admin update RPC for live remote config & Play update controls
CREATE OR REPLACE FUNCTION public.admin_update_app_remote_config(
    p_latest_version_code INT,
    p_latest_version_name TEXT,
    p_min_supported_version_code INT,
    p_force_update BOOLEAN,
    p_update_title TEXT,
    p_update_notes TEXT,
    p_maintenance_mode BOOLEAN,
    p_maintenance_message TEXT,
    p_announcement_banner TEXT,
    p_announcement_active BOOLEAN,
    p_enable_problem_posting BOOLEAN,
    p_enable_lucky_ai BOOLEAN,
    p_enable_contractor_unlock BOOLEAN,
    p_play_store_url TEXT
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_safe_latest INT := GREATEST(1, COALESCE(p_latest_version_code, 1));
    v_safe_min INT := GREATEST(1, LEAST(COALESCE(p_min_supported_version_code, 1), v_safe_latest));
BEGIN
    IF NOT public.is_admin() THEN
        RAISE EXCEPTION 'Only the admin can update live app configuration.';
    END IF;

    INSERT INTO public.app_remote_config (
        id,
        latest_version_code,
        latest_version_name,
        min_supported_version_code,
        force_update,
        update_title,
        update_notes,
        maintenance_mode,
        maintenance_message,
        announcement_banner,
        announcement_active,
        enable_problem_posting,
        enable_lucky_ai,
        enable_contractor_unlock,
        play_store_url,
        updated_by,
        updated_at
    ) VALUES (
        'default',
        v_safe_latest,
        COALESCE(NULLIF(trim(p_latest_version_name), ''), '1.0'),
        v_safe_min,
        COALESCE(p_force_update, FALSE),
        COALESCE(NULLIF(trim(p_update_title), ''), 'New Mitr update available'),
        COALESCE(trim(p_update_notes), ''),
        COALESCE(p_maintenance_mode, FALSE),
        COALESCE(NULLIF(trim(p_maintenance_message), ''), 'Mitr is undergoing quick maintenance. Please check back shortly.'),
        COALESCE(trim(p_announcement_banner), ''),
        COALESCE(p_announcement_active, FALSE),
        COALESCE(p_enable_problem_posting, TRUE),
        COALESCE(p_enable_lucky_ai, TRUE),
        COALESCE(p_enable_contractor_unlock, TRUE),
        COALESCE(trim(p_play_store_url), ''),
        COALESCE(auth.jwt() ->> 'email', ''),
        now()
    )
    ON CONFLICT (id) DO UPDATE SET
        latest_version_code = EXCLUDED.latest_version_code,
        latest_version_name = EXCLUDED.latest_version_name,
        min_supported_version_code = EXCLUDED.min_supported_version_code,
        force_update = EXCLUDED.force_update,
        update_title = EXCLUDED.update_title,
        update_notes = EXCLUDED.update_notes,
        maintenance_mode = EXCLUDED.maintenance_mode,
        maintenance_message = EXCLUDED.maintenance_message,
        announcement_banner = EXCLUDED.announcement_banner,
        announcement_active = EXCLUDED.announcement_active,
        enable_problem_posting = EXCLUDED.enable_problem_posting,
        enable_lucky_ai = EXCLUDED.enable_lucky_ai,
        enable_contractor_unlock = EXCLUDED.enable_contractor_unlock,
        play_store_url = EXCLUDED.play_store_url,
        updated_by = EXCLUDED.updated_by,
        updated_at = now();
END;
$$;

-- -----------------------------------------------------------------------------
-- 6. REVENUECAT ENTITLEMENT SYNC & SERVER-SIDE 3-DAY CONTRACTOR FREE TRIAL
-- -----------------------------------------------------------------------------

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Idempotent user columns for server-side 3-day trial & RevenueCat entitlement mirror
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS trial_start_at TIMESTAMPTZ;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS contractor_expires_at TIMESTAMPTZ;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS subscription_status TEXT NOT NULL DEFAULT 'NONE';
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS billing_issue_detected BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS will_renew BOOLEAN NOT NULL DEFAULT FALSE;

-- Permanent anti-abuse trial registry (keyed by SHA-256 of normalized email).
-- Intentionally NEVER deleted by delete_my_account() so reinstalling, logging out,
-- or deleting & re-registering can NEVER restart the 3-day free trial.
CREATE TABLE IF NOT EXISTS public.contractor_trial_registry (
    identity_hash TEXT PRIMARY KEY,
    first_user_id TEXT NOT NULL,
    trial_start_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE public.contractor_trial_registry ENABLE ROW LEVEL SECURITY;

-- Zero client read/write access on trial registry (managed strictly via SECURITY DEFINER RPC)
DROP POLICY IF EXISTS contractor_trial_registry_deny_all ON public.contractor_trial_registry;
CREATE POLICY contractor_trial_registry_deny_all ON public.contractor_trial_registry
    FOR ALL TO authenticated
    USING (FALSE)
    WITH CHECK (FALSE);

-- Idempotent RevenueCat webhook event log (service-role written only)
CREATE TABLE IF NOT EXISTS public.revenuecat_events (
    event_id TEXT PRIMARY KEY,
    app_user_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    entitlement_id TEXT NOT NULL DEFAULT 'contractor_pro',
    product_id TEXT NOT NULL DEFAULT '',
    expires_at TIMESTAMPTZ,
    payload JSONB,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE public.revenuecat_events ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS revenuecat_events_admin_read ON public.revenuecat_events;
CREATE POLICY revenuecat_events_admin_read ON public.revenuecat_events
    FOR SELECT TO authenticated
    USING (public.is_admin());

-- Update authoritative contractor access check to honor:
--   1. Active RevenueCat entitlement (synced via webhook or promo grant)
--   2. Active 3-day server-side free trial for eligible new Contractor signups
CREATE OR REPLACE FUNCTION public.is_subscribed_contractor()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.id = auth.uid()::TEXT
          AND u.role = 'CONTRACTOR'
          AND (
              (
                  u.subscription_active = TRUE
                  AND u.subscription_status IN ('ACTIVE', 'CANCELLED_ACTIVE', 'BILLING_RETRY', 'PROMOTIONAL')
                  AND (u.contractor_expires_at IS NULL OR now() < u.contractor_expires_at)
              )
              OR (
                  u.trial_start_at IS NOT NULL
                  AND now() < u.trial_start_at + INTERVAL '3 days'
              )
          )
    );
$$;

-- Server-only 3-day free trial starter (brand-new Contractor accounts ONLY).
-- Existing users, returning users, or re-registered accounts NEVER receive a trial.
CREATE OR REPLACE FUNCTION public.start_contractor_trial_if_eligible()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_email TEXT := lower(trim(COALESCE(auth.jwt() ->> 'email', '')));
    v_identity_hash TEXT;
    v_existing_user RECORD;
    v_existing_trial TIMESTAMPTZ;
    v_now TIMESTAMPTZ := now();
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    SELECT id, profile_completed, trial_start_at, created_at
    INTO v_existing_user
    FROM public.users
    WHERE id = v_uid;

    -- Already has a recorded trial on this account -> return existing timestamp, never restart
    IF v_existing_user.trial_start_at IS NOT NULL THEN
        RETURN jsonb_build_object(
            'granted', FALSE,
            'already_started', TRUE,
            'trial_start_at', v_existing_user.trial_start_at
        );
    END IF;

    -- Existing user who already completed onboarding earlier -> never eligible for new-user trial
    IF v_existing_user.profile_completed = TRUE THEN
        RETURN jsonb_build_object('granted', FALSE, 'reason', 'EXISTING_USER');
    END IF;

    -- Permanent identity hash check (blocks re-registration / uninstall / re-login trial abuse)
    v_identity_hash := encode(
        digest(COALESCE(NULLIF(v_email, ''), 'uid:' || v_uid), 'sha256'),
        'hex'
    );

    SELECT trial_start_at INTO v_existing_trial
    FROM public.contractor_trial_registry
    WHERE identity_hash = v_identity_hash OR first_user_id = v_uid
    LIMIT 1;

    IF v_existing_trial IS NOT NULL THEN
        -- Copy original historical trial_start_at so client knows trial already elapsed
        UPDATE public.users
        SET trial_start_at = v_existing_trial,
            updated_at = v_now
        WHERE id = v_uid;

        RETURN jsonb_build_object(
            'granted', FALSE,
            'reason', 'TRIAL_ALREADY_USED',
            'trial_start_at', v_existing_trial
        );
    END IF;

    -- Eligible new Contractor signup -> record trial permanently on server
    INSERT INTO public.contractor_trial_registry (identity_hash, first_user_id, trial_start_at)
    VALUES (v_identity_hash, v_uid, v_now)
    ON CONFLICT (identity_hash) DO NOTHING;

    UPDATE public.users
    SET trial_start_at = v_now,
        updated_at = v_now
    WHERE id = v_uid;

    RETURN jsonb_build_object(
        'granted', TRUE,
        'trial_start_at', v_now
    );
END;
$$;

-- Server-only redeem code claim RPC (called by the redeem-contractor-code Edge Function
-- before granting the RevenueCat promotional entitlement for 'contractor_pro').
CREATE OR REPLACE FUNCTION public.claim_redeem_code_for_promo(
    p_code TEXT,
    p_user_name TEXT DEFAULT '',
    p_user_email TEXT DEFAULT '',
    p_mobile_number TEXT DEFAULT ''
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid TEXT := auth.uid()::TEXT;
    v_clean_code TEXT := upper(trim(COALESCE(p_code, '')));
    v_hash TEXT;
    v_cfg RECORD;
    v_attempts INT := 0;
    v_already_used BOOLEAN := FALSE;
    v_now TIMESTAMPTZ := now();
    v_expires_at TIMESTAMPTZ := v_now + INTERVAL '90 days';
BEGIN
    IF v_uid IS NULL THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'UNAUTHENTICATED', 'message', 'Please sign in to redeem a code.');
    END IF;

    IF length(v_clean_code) < 4 THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'INVALID_CODE', 'message', 'Invalid redeem code. Please check the code and try again.');
    END IF;

    SELECT * INTO v_cfg FROM public.redeem_config WHERE id = 'default' FOR UPDATE;
    IF NOT FOUND OR NOT v_cfg.enabled THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'DISABLED', 'message', 'Redeem codes are currently unavailable.');
    END IF;

    IF v_cfg.expires_at IS NOT NULL AND v_now > v_cfg.expires_at THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'EXPIRED_CODE', 'message', 'This redeem code has expired.');
    END IF;

    IF v_cfg.max_uses > 0 AND v_cfg.current_uses >= v_cfg.max_uses THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'LIMIT_REACHED', 'message', 'This redeem code has reached its usage limit.');
    END IF;

    SELECT EXISTS(
        SELECT 1 FROM public.redeem_redemptions WHERE user_id = v_uid
    ) INTO v_already_used;

    IF v_already_used THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'ALREADY_USED', 'message', 'This redeem code has already been used on your account.');
    END IF;

    SELECT COALESCE(failed_attempts, 0) INTO v_attempts
    FROM public.redeem_attempts WHERE user_id = v_uid;

    IF v_attempts >= 3 THEN
        RETURN jsonb_build_object('ok', FALSE, 'code', 'RATE_LIMITED', 'message', 'Too many incorrect attempts. Please try again later.');
    END IF;

    v_hash := encode(digest(v_clean_code, 'sha256'), 'hex');
    IF v_hash <> lower(v_cfg.code_hash) THEN
        INSERT INTO public.redeem_attempts (user_id, failed_attempts, last_attempt_at)
        VALUES (v_uid, 1, v_now)
        ON CONFLICT (user_id) DO UPDATE SET
            failed_attempts = public.redeem_attempts.failed_attempts + 1,
            last_attempt_at = v_now;
        RETURN jsonb_build_object('ok', FALSE, 'code', 'INVALID_CODE', 'message', 'Invalid redeem code. Please check the code and try again.');
    END IF;

    -- Valid code -> record single-use claim and increment usage counter atomically
    INSERT INTO public.redeem_redemptions (
        id, user_id, user_name, user_email, mobile_number, code_label, redeemed_at
    ) VALUES (
        v_uid, v_uid, COALESCE(p_user_name, ''), COALESCE(p_user_email, ''),
        COALESCE(p_mobile_number, ''), 'PROMO', v_now
    );

    UPDATE public.redeem_config
    SET current_uses = current_uses + 1,
        updated_at = v_now
    WHERE id = 'default';

    UPDATE public.redeem_status
    SET current_uses = current_uses + 1,
        updated_at = v_now
    WHERE id = 'default';

    DELETE FROM public.redeem_attempts WHERE user_id = v_uid;

    UPDATE public.users
    SET contractor_unlocked = TRUE,
        contractor_unlocked_at = v_now,
        contractor_duration_days = 90,
        contractor_expires_at = v_expires_at,
        contractor_unlock_method = 'REDEEM',
        contractor_state = 'SUBSCRIBED_ACTIVE',
        subscription_active = TRUE,
        subscription_status = 'PROMOTIONAL',
        subscription_product_id = 'contractor_access_promo_3m',
        billing_issue_detected = FALSE,
        will_renew = FALSE,
        updated_at = v_now
    WHERE id = v_uid;

    RETURN jsonb_build_object(
        'ok', TRUE,
        'entitlement_id', 'contractor_access',
        'duration', 'three_month',
        'expires_at', v_expires_at
    );
END;
$$;

-- =============================================================================
-- 7. UNIFIED AUTH (OTP + GOOGLE), CONTRACTOR_ACCESS 5-STATE TRIAL/SUBSCRIPTION
--    & ROUTED NOTIFICATIONS SCHEMA
-- =============================================================================

-- 7.1 Users table extensions for 5-state Contractor lifecycle & anti-abuse tracking
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS contractor_state TEXT NOT NULL DEFAULT 'NEW';
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS trial_used BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS trial_expires_at TIMESTAMPTZ;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS google_sub TEXT;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS device_id_hash TEXT;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS existing_user_before_trial_launch BOOLEAN NOT NULL DEFAULT FALSE;

-- Enforce valid 5-state values
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'users_contractor_state_check'
    ) THEN
        ALTER TABLE public.users
            ADD CONSTRAINT users_contractor_state_check
            CHECK (contractor_state IN (
                'NEW',
                'TRIAL_ACTIVE',
                'TRIAL_EXPIRED_LOCKED',
                'SUBSCRIBED_ACTIVE',
                'SUBSCRIPTION_EXPIRED_LOCKED'
            ));
    END IF;
END $$;

-- Mark existing pre-launch accounts so they NEVER receive the new-user free trial
UPDATE public.users
SET existing_user_before_trial_launch = TRUE
WHERE profile_completed = TRUE
  AND trial_start_at IS NULL
  AND trial_used = FALSE
  AND existing_user_before_trial_launch = FALSE;

-- 7.2 Unified identity mapping: Mobile OTP + Google Sign-In always link to ONE user account
CREATE TABLE IF NOT EXISTS public.user_identities (
    identity_type TEXT NOT NULL CHECK (identity_type IN ('PHONE', 'GOOGLE')),
    identity_key TEXT NOT NULL,
    user_id TEXT NOT NULL,
    linked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (identity_type, identity_key)
);

CREATE INDEX IF NOT EXISTS idx_user_identities_user_id ON public.user_identities (user_id);

ALTER TABLE public.user_identities ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS user_identities_self_read ON public.user_identities;
CREATE POLICY user_identities_self_read ON public.user_identities
    FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());

-- 7.3 Server-only OTP verification & rate limiting (zero client access)
CREATE TABLE IF NOT EXISTS public.otp_verifications (
    phone_e164 TEXT PRIMARY KEY,
    otp_hash TEXT NOT NULL,
    otp_salt TEXT NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    expires_at TIMESTAMPTZ NOT NULL,
    last_sent_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.otp_rate_limits (
    rate_key TEXT PRIMARY KEY,
    send_count INT NOT NULL DEFAULT 1,
    window_started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    blocked_until TIMESTAMPTZ
);

ALTER TABLE public.otp_verifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.otp_rate_limits ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS otp_verifications_deny_all ON public.otp_verifications;
CREATE POLICY otp_verifications_deny_all ON public.otp_verifications
    FOR ALL TO authenticated USING (FALSE) WITH CHECK (FALSE);

DROP POLICY IF EXISTS otp_rate_limits_deny_all ON public.otp_rate_limits;
CREATE POLICY otp_rate_limits_deny_all ON public.otp_rate_limits
    FOR ALL TO authenticated USING (FALSE) WITH CHECK (FALSE);

-- 7.4 Multi-factor permanent trial anti-abuse registry (one trial per mobile, Google account, and device)
-- NEVER deleted by delete_my_account() so uninstall/delete/re-register cannot restart the 3-day trial.
ALTER TABLE public.contractor_trial_registry ADD COLUMN IF NOT EXISTS mobile_hash TEXT;
ALTER TABLE public.contractor_trial_registry ADD COLUMN IF NOT EXISTS google_hash TEXT;
ALTER TABLE public.contractor_trial_registry ADD COLUMN IF NOT EXISTS device_hash TEXT;
ALTER TABLE public.contractor_trial_registry ADD COLUMN IF NOT EXISTS trial_expires_at TIMESTAMPTZ;

CREATE UNIQUE INDEX IF NOT EXISTS idx_trial_registry_mobile_hash
    ON public.contractor_trial_registry (mobile_hash) WHERE mobile_hash IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS idx_trial_registry_google_hash
    ON public.contractor_trial_registry (google_hash) WHERE google_hash IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS idx_trial_registry_device_hash
    ON public.contractor_trial_registry (device_hash) WHERE device_hash IS NOT NULL;

-- 7.5 Routed Notifications & Notification Preferences
-- Routing rule:
--   priority_home = TRUE  -> Critical only (ROLE changes / lock, labour PAYMENT issues): Home + Notifications
--   priority_home = FALSE -> Offers, updates, reminders, trial reminders, receipts, system: Notifications ONLY
CREATE TABLE IF NOT EXISTS public.app_notifications (
    id TEXT PRIMARY KEY DEFAULT gen_random_uuid()::TEXT,
    user_id TEXT NOT NULL,
    category TEXT NOT NULL CHECK (category IN ('PAYMENTS', 'ROLE', 'OFFERS', 'SYSTEM')),
    priority_home BOOLEAN NOT NULL DEFAULT FALSE,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    action_type TEXT NOT NULL DEFAULT '',
    action_label TEXT NOT NULL DEFAULT '',
    action_target TEXT NOT NULL DEFAULT '',
    dedupe_key TEXT,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_app_notifications_user_created
    ON public.app_notifications (user_id, created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS idx_app_notifications_user_dedupe
    ON public.app_notifications (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL;

ALTER TABLE public.app_notifications ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS app_notifications_self_select ON public.app_notifications;
CREATE POLICY app_notifications_self_select ON public.app_notifications
    FOR SELECT TO authenticated
    USING (user_id = auth.uid()::TEXT OR public.is_admin());

DROP POLICY IF EXISTS app_notifications_self_update ON public.app_notifications;
CREATE POLICY app_notifications_self_update ON public.app_notifications
    FOR UPDATE TO authenticated
    USING (user_id = auth.uid()::TEXT)
    WITH CHECK (user_id = auth.uid()::TEXT);

DROP POLICY IF EXISTS app_notifications_self_delete ON public.app_notifications;
CREATE POLICY app_notifications_self_delete ON public.app_notifications
    FOR DELETE TO authenticated
    USING (user_id = auth.uid()::TEXT);

CREATE TABLE IF NOT EXISTS public.notification_preferences (
    user_id TEXT PRIMARY KEY,
    payments_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    role_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    offers_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    system_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE public.notification_preferences ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS notification_prefs_self_all ON public.notification_preferences;
CREATE POLICY notification_prefs_self_all ON public.notification_preferences
    FOR ALL TO authenticated
    USING (user_id = auth.uid()::TEXT)
    WITH CHECK (user_id = auth.uid()::TEXT);

-- 7.6 Update authoritative server access check for contractor_access entitlement
CREATE OR REPLACE FUNCTION public.is_subscribed_contractor()
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.users u
        WHERE u.id = auth.uid()::TEXT
          AND u.role = 'CONTRACTOR'
          AND (
              (
                  u.contractor_state = 'SUBSCRIBED_ACTIVE'
                  AND u.subscription_active = TRUE
                  AND (u.contractor_expires_at IS NULL OR now() < u.contractor_expires_at)
              )
              OR (
                  u.contractor_state = 'TRIAL_ACTIVE'
                  AND u.trial_used = TRUE
                  AND COALESCE(u.trial_expires_at, u.trial_start_at + INTERVAL '3 days') > now()
              )
          )
    );
$$;
-- 7.7 Theme preference column (Light by default for every user, synced across devices)
ALTER TABLE public.users
    ADD COLUMN IF NOT EXISTS theme_mode TEXT NOT NULL DEFAULT 'light'
    CHECK (theme_mode IN ('light', 'dark'));
