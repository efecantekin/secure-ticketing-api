import http from "k6/http";
import { check, sleep } from "k6";
import { Counter } from "k6/metrics";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

// Özel iş metrikleri
const bookedCounter = new Counter("reservations_booked_201");
const conflictCounter = new Counter("reservations_rejected_409");
const serverErrorCounter = new Counter("server_errors_5xx");

export const options = {
  scenarios: {
    flash_sale_spike: {
      executor: "per-vu-iterations",
      vus: 50, // 50 eşzamanlı kullanıcı
      iterations: 3, // Her biri 3 deneme -> toplam 150 eşzamanlı rezervasyon isteği
      maxDuration: "30s",
    },
  },
  thresholds: {
    http_req_duration: ["p(95)<500"], // İsteklerin %95'i 500ms altında tamamlanmalı
    server_errors_5xx: ["count==0"], // Sıfır 5xx sunucu hatası
    reservations_booked_201: ["count==20"], // Tam olarak 20 koltuk satılmalı (zero overselling)
  },
};

export function setup() {
  // 1. Organizer Login
  const orgRes = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({
      email: "organizer@inghubs.com",
      password: "Organizer123!",
    }),
    { headers: { "Content-Type": "application/json" } },
  );
  const orgToken = orgRes.json("accessToken");

  // 2. 20 Kapasiteli Flash-Sale Etkinliği Oluştur
  const startsAt = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString();
  const endsAt = new Date(
    Date.now() + 7 * 24 * 60 * 60 * 1000 + 3 * 3600 * 1000,
  ).toISOString();

  const eventRes = http.post(
    `${BASE_URL}/api/events`,
    JSON.stringify({
      title: "K6 Flash Sale Stress Concert",
      venue: "Istanbul Arena",
      startsAt: startsAt,
      endsAt: endsAt,
      capacity: 20,
    }),
    {
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${orgToken}`,
      },
    },
  );
  const eventId = eventRes.json("id");

  // 3. Etkinliği Yayınla
  http.post(`${BASE_URL}/api/events/${eventId}/publish`, null, {
    headers: { Authorization: `Bearer ${orgToken}` },
  });

  // 4. Customer Login
  const custRes = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ email: "customer@inghubs.com", password: "Customer123!" }),
    { headers: { "Content-Type": "application/json" } },
  );

  return {
    eventId: eventId,
    customerToken: custRes.json("accessToken"),
  };
}

export default function (data) {
  const idempotencyKey = `k6-vu-${__VU}-iter-${__ITER}-${Date.now()}`;

  const res = http.post(
    `${BASE_URL}/api/events/${data.eventId}/reservations`,
    JSON.stringify({ seats: 1 }),
    {
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${data.customerToken}`,
        "Idempotency-Key": idempotencyKey,
      },
    },
  );

  if (res.status === 201) {
    bookedCounter.add(1);
  } else if (res.status === 409) {
    conflictCounter.add(1);
  } else if (res.status >= 500) {
    serverErrorCounter.add(1);
  }

  check(res, {
    "status is 201 (Booked) or 409 (Sold Out / Lock Conflict)": (r) =>
      r.status === 201 || r.status === 409,
  });

  sleep(0.05);
}
