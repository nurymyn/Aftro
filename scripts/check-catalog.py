"""Verify both public room reads against a running Aftro API and PostgreSQL."""

import argparse

import httpx


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:8000")
    args = parser.parse_args()

    with httpx.Client(base_url=args.url, timeout=10) as client:
        rooms = client.get("/api/v1/apartments").raise_for_status().json()
        assert {"demo-apartment", "demo-bedroom", "demo-kitchen"} <= {room["slug"] for room in rooms}
        assert all(room["width_m"] > 0 and room["length_m"] > 0 and room["height_m"] > 0 for room in rooms)
        print(f"PASS list: {len(rooms)} PostgreSQL rows and valid dimensions")

        for slug, width, length, height, finishes in (
            ("demo-apartment", 4.5, 3.6, 2.8, {"light", "warm"}),
            ("demo-bedroom", 3.8, 3.2, 2.7, {"warm"}),
            ("demo-kitchen", 3.6, 3.0, 2.7, {"light"}),
        ):
            room = client.get(f"/api/v1/apartments/{slug}").raise_for_status().json()
            assert room["slug"] == slug
            assert (room["width_m"], room["length_m"], room["height_m"]) == (width, length, height)
            assert {item["slug"] for item in room["finishes"]} == finishes
            assert all(item["wall_finish"] and item["floor_finish"] for item in room["finishes"])
            print(f"PASS detail: {slug} | {width} × {length} × {height} m | {len(finishes)} finishes")

        assert client.get("/api/v1/apartments/coursework-missing-room").status_code == 404
        print("PASS missing detail: HTTP 404")

        home = client.get("/preview/").raise_for_status().text
        catalog = client.get("/preview/catalog.html").raise_for_status().text
        assert 'href="./catalog.html"' in home and 'href="./catalog.html?room=demo-apartment"' in home
        assert 'id="catalog-list"' in catalog and 'id="catalog-detail"' in catalog
        print("PASS navigation: main-menu list and direct link to room details")


if __name__ == "__main__":
    main()
