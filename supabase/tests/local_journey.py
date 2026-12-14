"""Exercise real Supabase Auth, Edge Functions, RLS and two concurrent bookings on a disposable local stack."""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
import secrets
from threading import Barrier
from urllib.error import HTTPError
from urllib.parse import urlparse
from urllib.request import Request, urlopen
from uuid import uuid4


class ApiError(Exception):
    def __init__(self, status, response):
        super().__init__(f"API returned {status}: {response.get('message', response.get('code', 'error'))}")
        self.status = status
        self.response = response


class LocalStack:
    def __init__(self):
        self.url = os.environ.get("TEST_SUPABASE_URL", "http://127.0.0.1:54321").rstrip("/")
        if urlparse(self.url).hostname not in {"localhost", "127.0.0.1", "::1"}:
            raise ValueError("Run this fixture against a disposable local Supabase project")
        self.anon = os.environ["TEST_ANON_KEY"]
        self.service = os.environ["TEST_SERVICE_ROLE_KEY"]

    def call(self, path, payload=None, token=None, admin=False, method=None):
        key = self.service if admin else self.anon
        headers = {"apikey": key, "Content-Type": "application/json", "Prefer": "return=representation"}
        if token or admin:
            headers["Authorization"] = "Bearer " + (token or key)
        req = Request(self.url + path, data=None if payload is None else json.dumps(payload).encode(),
                      headers=headers, method=method or ("GET" if payload is None else "POST"))
        try:
            with urlopen(req, timeout=25) as response:
                body = response.read()
        except HTTPError as err:
            raise ApiError(err.code, json.loads(err.read() or b"{}")) from err
        return json.loads(body) if body else None

    def rpc(self, token, name, **params):
        return self.call("/rest/v1/rpc/" + name, params, token)

    def command(self, token, action, values, request_id=None):
        return self.rpc(token, "salon_command", action=action, input=values, request_id=request_id or str(uuid4()))

    def customer(self, name):
        email = str(uuid4()) + "@fixture.invalid"
        password = secrets.token_urlsafe(24)
        self.call("/auth/v1/signup", {"email": email, "password": password, "data": {"full_name": name}})
        return self.call("/auth/v1/token?grant_type=password", {"email": email, "password": password})

    def staff_login(self, code, password):
        return self.call("/functions/v1/staff", {"action": "login", "code": code, "password": password})["access_token"]


def main():
    stack = LocalStack()
    # Each run owns one isolated branch. Supabase's local db reset removes its test identities and audit trail.
    branch = stack.call("/rest/v1/branches", {"slug": "journey-" + str(uuid4()), "name": "Test branch", "timezone": "UTC"}, admin=True)[0]["id"]
    for tier in ("REGULAR", "PREMIUM", "ELITE"):
        stack.call("/rest/v1/membership_benefits", {"branch_id": branch, "tier": tier}, admin=True)
    owner_password = secrets.token_urlsafe(24)
    owner = stack.call("/auth/v1/admin/users", {"email": str(uuid4()) + "@fixture.invalid", "password": owner_password,
                       "email_confirm": True, "app_metadata": {"salon_staff": True}}, admin=True)
    entry = stack.call("/rest/v1/employees", {"profile_id": owner["id"], "branch_id": branch, "display_name": "Test owner", "designation": "Owner"}, admin=True)[0]
    stack.call("/rest/v1/employee_roles", {"employee_id": entry["id"], "role_code": "owner"}, admin=True)
    admin = stack.staff_login(entry["employee_code"], owner_password)
    assert "roles.manage" in stack.rpc(admin, "salon_view", section="identity")["permissions"]
    staff_password = secrets.token_urlsafe(24)
    staff = stack.call("/functions/v1/staff", {"action": "create", "name": "Test stylist", "role": "senior_stylist",
                       "designation": "Stylist", "password": staff_password, "request_id": str(uuid4())}, admin)
    stylist = stack.staff_login(staff["employee_code"], staff_password)
    try:
        stack.rpc(stylist, "salon_view", section="report")
        raise AssertionError("Stylist could read financial reports")
    except ApiError as err:
        assert err.status == 403, err
    day = (datetime.now(timezone.utc) + timedelta(days=1)).date()
    stack.command(admin, "schedule", {"employee_id": staff["id"], "weekday": day.isoweekday(), "opens": "09:00", "closes": "12:00"})
    category = stack.rpc(admin, "salon_view", section="catalog")["categories"][0]["id"]
    service = stack.command(admin, "service", {"name": "Test service", "category_id": category, "price": "100", "minutes": 30})["id"]
    people = [stack.customer("Test member " + str(i)) for i in range(2)]
    for person in people:
        stack.call("/rest/v1/customers?profile_id=eq." + person["user"]["id"], {"branch_id": branch}, admin=True, method="PATCH")
    query = {"service_id": service, "employee_id": staff["id"], "date": str(day)}
    slot = stack.rpc(people[0]["access_token"], "available_slots", input=query)[0]["starts_at"]
    quote = stack.rpc(people[0]["access_token"], "booking_quote", input=query)
    selection = {**query, "starts_at": slot, "expected_total": quote["total"]}
    barrier = Barrier(2)

    def reserve(person):
        token, request_id = person["access_token"], str(uuid4())
        barrier.wait(timeout=10)
        try:
            return token, request_id, stack.command(token, "book", selection, request_id)["id"]
        except ApiError as err:
            if err.response.get("code") not in {"23P01", "P0001"}:
                raise
            return token, request_id, None

    with ThreadPoolExecutor(max_workers=2) as executor:
        results = list(executor.map(reserve, people))
    winners = [r for r in results if r[2]]
    assert len(winners) == 1, "Exactly one reservation must occupy the slot"
    token, key, appointment = winners[0]
    assert stack.command(token, "book", selection, key)["id"] == appointment
    loser = next(r[0] for r in results if r[2] is None)
    assert not stack.rpc(loser, "salon_view", section="visits")["visits"]
    assert len(stack.rpc(stylist, "salon_view", section="visits")["visits"]) == 1
    stack.command(token, "visit_status", {"id": appointment, "status": "cancelled"})
    assert slot in [v["starts_at"] for v in stack.rpc(loser, "available_slots", input=query)]
    print("Passed registration, customer/owner/employee login, role isolation, concurrent booking, retry and cancellation.")


if __name__ == "__main__":
    main()
