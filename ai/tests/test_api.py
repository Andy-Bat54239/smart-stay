from fastapi.testclient import TestClient

from main import app

client = TestClient(app)


def test_health():
    assert client.get("/health").json() == {"status": "UP"}


def test_forecast_contract():
    body = {
        "today": "2027-03-01",
        "horizon": 10,
        "rooms": {"Solo": 2, "Duo": 5, "VIP": 4, "Standard": 1},
        "stays": [
            {"type": "Duo", "checkIn": "2027-02-20", "checkOut": "2027-02-22", "created": "2027-02-10", "status": "checked-out"},
            {"type": "VIP", "checkIn": "2027-03-02", "checkOut": "2027-03-04", "created": "2027-02-25", "status": "confirmed"},
        ],
        "events": [{"start": "2027-03-05", "end": "2027-03-05", "points": 12}],
    }
    res = client.post("/forecast", json=body)
    assert res.status_code == 200
    data = res.json()
    assert data["method"] == "seasonality+pickup"
    assert len(data["days"]) == 10
    day = data["days"][1]
    assert set(day) == {"date", "lead", "holiday", "eventPoints", "total", "types"}
    assert set(day["types"]) == {"Solo", "Duo", "VIP", "Standard"}
    assert set(day["total"]) == {"expected", "occupancy", "low", "high", "onBooks", "capacity"}
    assert day["types"]["VIP"]["onBooks"] == 1
    assert day["total"]["capacity"] == 12
    assert data["days"][4]["eventPoints"] == 12
    assert set(data["backtest"]) == {"mape", "accuracy", "weeks", "recent"}
    assert len(data["factors"]["weekday"]) == 7 and len(data["factors"]["month"]) == 12


def test_rejects_bad_requests():
    assert client.post("/forecast", json={"today": "2027-03-01", "rooms": {}}).status_code == 422
    assert client.post("/forecast", json={"today": "2027-03-01", "rooms": {"Duo": 1}, "horizon": 500}).status_code == 422
    bad_event = {"today": "2027-03-01", "rooms": {"Duo": 1}, "events": [{"start": "2027-03-05", "end": "2027-03-04", "points": 5}]}
    assert client.post("/forecast", json=bad_event).status_code == 422
