"""Supabase client over plain HTTPS (stdlib only).

Auth: /auth/v1/signup and /auth/v1/token (password + refresh).
Data: PostgREST /rest/v1/<table> and /rest/v1/rpc/<fn>.
A missing RPC (schema not run on the server yet) raises
ServerNotReady so the bridge stops honestly instead of
pretending to be connected.
"""
import json
import urllib.error
import urllib.parse
import urllib.request


class ApiError(Exception):
    def __init__(self, status, body):
        self.status = status
        self.body = body or ""
        super().__init__("HTTP %s: %s" % (status, self.body[:300]))

    @property
    def code(self):
        try:
            return str(json.loads(self.body).get("code") or "")
        except Exception:
            return ""

    @property
    def message(self):
        try:
            obj = json.loads(self.body)
            return str(obj.get("message") or obj.get("msg") or self.body)
        except Exception:
            return self.body


class ServerNotReady(ApiError):
    """The TXBot schema has not been run on the server yet."""


def _looks_like_missing_rpc(err: ApiError) -> bool:
    if err.code in ("PGRST202", "PGRST205", "42P01", "42883"):
        return True
    text = (err.body or "").lower()
    return ("could not find the function" in text
            or "does not exist" in text and "txbot" in text)


class Supabase:
    def __init__(self, url: str, publishable_key: str):
        self.url = url.rstrip("/")
        self.key = publishable_key
        self.access_token = None
        self.refresh_token = None
        self.user_id = None

    def _request(self, method, path, body=None, auth=True, extra=None):
        headers = {"apikey": self.key, "Content-Type": "application/json"}
        if auth and self.access_token:
            headers["Authorization"] = "Bearer " + self.access_token
        else:
            headers["Authorization"] = "Bearer " + self.key
        if extra:
            headers.update(extra)
        data = None
        if body is not None:
            data = json.dumps(body).encode("utf-8")
        req = urllib.request.Request(
            self.url + path, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                raw = resp.read().decode("utf-8")
                return json.loads(raw) if raw.strip() else None
        except urllib.error.HTTPError as e:
            raise ApiError(e.code, e.read().decode("utf-8", "replace"))
        except urllib.error.URLError as e:
            raise ApiError(0, "network: %s" % e.reason)

    # -- auth ----------------------------------------------------------
    def _adopt_session(self, payload):
        if not payload:
            return False
        self.access_token = payload.get("access_token")
        self.refresh_token = payload.get("refresh_token")
        user = payload.get("user") or {}
        self.user_id = user.get("id") or self.user_id
        return bool(self.access_token)

    def sign_up(self, email: str, password: str):
        payload = self._request(
            "POST", "/auth/v1/signup",
            {"email": email, "password": password}, auth=False)
        self._adopt_session(payload)
        if payload and payload.get("id"):
            self.user_id = payload["id"]
        return payload

    def sign_in(self, email: str, password: str):
        payload = self._request(
            "POST", "/auth/v1/token?grant_type=password",
            {"email": email, "password": password}, auth=False)
        if not self._adopt_session(payload):
            raise ApiError(401, "sign-in returned no session")
        return payload

    def refresh(self):
        if not self.refresh_token:
            return False
        try:
            payload = self._request(
                "POST", "/auth/v1/token?grant_type=refresh_token",
                {"refresh_token": self.refresh_token}, auth=False)
        except ApiError:
            return False
        return self._adopt_session(payload)

    # -- PostgREST -------------------------------------------------------
    def rpc(self, name: str, params: dict = None):
        try:
            return self._request("POST", "/rest/v1/rpc/" + name,
                                 params or {})
        except ApiError as e:
            if _looks_like_missing_rpc(e):
                raise ServerNotReady(e.status, e.body)
            raise

    def select(self, table: str, query: str):
        return self._request("GET", "/rest/v1/%s?%s" % (table, query))

    def insert(self, table: str, row: dict, representation=False):
        extra = {"Prefer": "return=representation"} if representation else {}
        return self._request("POST", "/rest/v1/" + table, row, extra=extra)

    def update(self, table: str, query: str, patch: dict):
        return self._request(
            "PATCH", "/rest/v1/%s?%s" % (table, query), patch)


def q(value: str) -> str:
    return urllib.parse.quote(str(value), safe="")
