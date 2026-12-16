-- Secure, single-use invitation for administrator-created salaried client accounts.
-- A client with an invitation is never treated as a legacy pre-KYC account.
create table app.client_onboarding_invitations (
  id bigint generated always as identity primary key,
  client_id integer not null references app.clients(id),
  token_hash varchar(64) not null unique,
  expires_at timestamptz not null,
  consumed_at timestamptz,
  created_at timestamptz not null default now()
);
create index client_onboarding_invitations_client_idx
  on app.client_onboarding_invitations(client_id);
alter table app.client_onboarding_invitations enable row level security;
revoke all on app.client_onboarding_invitations from anon, authenticated;
create policy deny_api_roles on app.client_onboarding_invitations
  as restrictive for all to anon, authenticated using (false) with check (false);
