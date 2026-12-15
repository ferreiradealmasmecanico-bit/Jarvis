package com.jarvins.app;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.provider.CalendarContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** O "bom dia" do vídeo: hora, clima, agenda, notícias e bateria, tudo falado. */
final class Briefing {
    private Briefing() {}

    static String build(Context c) {
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR_OF_DAY);
        StringBuilder sb = new StringBuilder();
        sb.append(h < 12 ? "Bom dia" : (h < 18 ? "Boa tarde" : "Boa noite")).append(". ").append(hora(now)).append(' ');
        sb.append(safe(weather(c), "Não consegui ver o clima agora.")).append(' ');
        sb.append(safe(agenda(c), "Não consegui ler a sua agenda.")).append(' ');
        String n = safe(news(c), "");
        if (!n.isEmpty()) sb.append(n).append(' ');
        try {
            BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
            int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if (pct > 0) sb.append("Sua bateria está em ").append(pct).append(" por cento.");
        } catch (Exception ignored) { }
        return sb.toString().trim();
    }

    private static String safe(String s, String fallback) {
        return s == null ? fallback : s;
    }

    private static String hora(Calendar c) {
        int h = c.get(Calendar.HOUR_OF_DAY);
        int m = c.get(Calendar.MINUTE);
        return m == 0 ? "São " + h + " horas em ponto." : "São " + h + " e " + m + ".";
    }

    // ---------- clima (Open-Meteo, sem chave) ----------

    private static String weather(Context c) {
        try {
            String city = Prefs.str(c, "cidade", "").trim();
            double[] xy = coords(c, city);
            if (xy == null) {
                return "Para eu dizer o clima, informe sua cidade nas configurações.";
            }
            String j = Net.get("https://api.open-meteo.com/v1/forecast?latitude=" + xy[0] + "&longitude=" + xy[1]
                    + "&current=temperature_2m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                    + "&timezone=auto&forecast_days=1", 8000);
            JSONObject o = new JSONObject(j);
            long now = Math.round(o.getJSONObject("current").getDouble("temperature_2m"));
            JSONObject d = o.getJSONObject("daily");
            long max = Math.round(d.getJSONArray("temperature_2m_max").getDouble(0));
            long min = Math.round(d.getJSONArray("temperature_2m_min").getDouble(0));
            long rain = Math.round(d.getJSONArray("precipitation_probability_max").optDouble(0, 0));
            return (city.isEmpty() ? "Agora" : "Em " + city + ", agora") + " faz " + now + " graus. Hoje a mínima é "
                    + min + " e a máxima " + max + ", com " + rain + " por cento de chance de chuva.";
        } catch (Exception e) {
            return null;
        }
    }

    private static double[] coords(Context c, String city) throws Exception {
        if (!city.isEmpty()) {
            String j = Net.get("https://geocoding-api.open-meteo.com/v1/search?name=" + URLEncoder.encode(city, "UTF-8")
                    + "&count=1&language=pt&format=json", 8000);
            JSONArray r = new JSONObject(j).optJSONArray("results");
            if (r != null && r.length() > 0) {
                JSONObject o = r.getJSONObject(0);
                return new double[]{o.getDouble("latitude"), o.getDouble("longitude")};
            }
        }
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                try {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null) return new double[]{l.getLatitude(), l.getLongitude()};
                } catch (Exception ignored) { }
            }
        }
        return null;
    }

    // ---------- agenda ----------

    private static String agenda(Context c) {
        if (c.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Preciso da permissão de agenda para ler seus compromissos.";
        }
        Cursor cur = null;
        try {
            Calendar s = Calendar.getInstance();
            Calendar e = Calendar.getInstance();
            e.set(Calendar.HOUR_OF_DAY, 23);
            e.set(Calendar.MINUTE, 59);
            long now = s.getTimeInMillis();
            s.set(Calendar.HOUR_OF_DAY, 0);
            s.set(Calendar.MINUTE, 0);
            s.set(Calendar.SECOND, 0);
            android.net.Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
            ContentUris.appendId(b, s.getTimeInMillis());
            ContentUris.appendId(b, e.getTimeInMillis());
            cur = c.getContentResolver().query(b.build(),
                    new String[]{CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY},
                    null, null, CalendarContract.Instances.BEGIN + " ASC");
            List<String> items = new ArrayList<>();
            while (cur != null && cur.moveToNext()) {
                String title = cur.getString(0);
                long begin = cur.getLong(1);
                boolean allDay = cur.getInt(2) == 1;
                if (title == null || title.trim().isEmpty()) continue;
                if (!allDay && begin < now - 3600000L) continue;
                if (allDay) {
                    items.add(title);
                } else {
                    Calendar t = Calendar.getInstance();
                    t.setTimeInMillis(begin);
                    int mi = t.get(Calendar.MINUTE);
                    items.add("às " + t.get(Calendar.HOUR_OF_DAY) + (mi == 0 ? " horas" : " e " + mi) + ", " + title);
                }
            }
            if (items.isEmpty()) return "Você não tem mais compromissos hoje.";
            StringBuilder sb = new StringBuilder("Você tem " + items.size() + (items.size() == 1 ? " compromisso" : " compromissos") + " hoje: ");
            for (int i = 0; i < Math.min(4, items.size()); i++) sb.append(i > 0 ? ". " : "").append(items.get(i));
            return sb.append('.').toString();
        } catch (Exception ex) {
            return null;
        } finally {
            if (cur != null) cur.close();
        }
    }

    // ---------- notícias (RSS) ----------

    private static String news(Context c) {
        try {
            String feed = Prefs.str(c, "feed", "").trim();
            if (feed.isEmpty()) feed = "https://g1.globo.com/rss/g1/";
            String x = Net.get(feed, 8000);
            Matcher m = Pattern.compile("<item>.*?<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>", Pattern.DOTALL).matcher(x);
            StringBuilder sb = new StringBuilder("Nas notícias: ");
            int n = 0;
            while (m.find() && n < 3) {
                String t = m.group(1).trim().replace("&amp;", "&").replace("&quot;", "\"")
                        .replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">");
                if (t.isEmpty()) continue;
                sb.append(n > 0 ? " " : "").append(t.replaceAll("[.!?]+$", "")).append('.');
                n++;
            }
            return n == 0 ? null : sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
