/*
 * Copyright 2026 SimIS Inc. (https://www.simiscms.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.simisinc.platform.application.maps;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One representative point per country, for placing a single marker per country on a map.
 *
 * <p>The analytics map plots visits by country. Precise coordinates are not stored for anonymous
 * visitors (see SaveSessionCommand), so a country-level map needs somewhere to put each country's
 * marker that does not come from any visitor. This table supplies it: the point is a principal
 * city of the country and says nothing about where an individual visitor was.
 *
 * <p>Source: the tz database's zone.tab (release 2026f), which is in the public domain. Each
 * country takes the coordinates of its first row there. Six countries take a later row instead,
 * because the first one is an outlying island or exclave, or sits at one edge of a very wide
 * country: AU (Australia/Sydney), BR (America/Sao_Paulo), CA (America/Winnipeg), RU
 * (Europe/Moscow), UA (Europe/Kyiv) and US (America/Chicago). XK (Kosovo) is not an ISO 3166 code
 * and so is not in zone.tab; MaxMind reports it, and it is added by hand at Pristina.
 *
 * @author elizabeth houser
 */
public class CountryCoordinatesCommand {

  private static final Map<String, double[]> COORDINATES = new HashMap<>(512);

  private static void add(String countryIso, double latitude, double longitude) {
    COORDINATES.put(countryIso, new double[] {latitude, longitude});
  }

  static {
    add("AD", 42.50, 1.52); // Europe/Andorra
    add("AE", 25.30, 55.30); // Asia/Dubai
    add("AF", 34.52, 69.20); // Asia/Kabul
    add("AG", 17.05, -61.80); // America/Antigua
    add("AI", 18.20, -63.07); // America/Anguilla
    add("AL", 41.33, 19.83); // Europe/Tirane
    add("AM", 40.18, 44.50); // Asia/Yerevan
    add("AO", -8.80, 13.23); // Africa/Luanda
    add("AQ", -77.83, 166.60); // Antarctica/McMurdo
    add("AR", -34.60, -58.45); // America/Argentina/Buenos_Aires
    add("AS", -14.27, -170.70); // Pacific/Pago_Pago
    add("AT", 48.22, 16.33); // Europe/Vienna
    add("AU", -33.87, 151.22); // Australia/Sydney
    add("AW", 12.50, -69.97); // America/Aruba
    add("AX", 60.10, 19.95); // Europe/Mariehamn
    add("AZ", 40.38, 49.85); // Asia/Baku
    add("BA", 43.87, 18.42); // Europe/Sarajevo
    add("BB", 13.10, -59.62); // America/Barbados
    add("BD", 23.72, 90.42); // Asia/Dhaka
    add("BE", 50.83, 4.33); // Europe/Brussels
    add("BF", 12.37, -1.52); // Africa/Ouagadougou
    add("BG", 42.68, 23.32); // Europe/Sofia
    add("BH", 26.38, 50.58); // Asia/Bahrain
    add("BI", -3.38, 29.37); // Africa/Bujumbura
    add("BJ", 6.48, 2.62); // Africa/Porto-Novo
    add("BL", 17.88, -62.85); // America/St_Barthelemy
    add("BM", 32.28, -64.77); // Atlantic/Bermuda
    add("BN", 4.93, 114.92); // Asia/Brunei
    add("BO", -16.50, -68.15); // America/La_Paz
    add("BQ", 12.15, -68.28); // America/Kralendijk
    add("BR", -23.53, -46.62); // America/Sao_Paulo
    add("BS", 25.08, -77.35); // America/Nassau
    add("BT", 27.47, 89.65); // Asia/Thimphu
    add("BW", -24.65, 25.92); // Africa/Gaborone
    add("BY", 53.90, 27.57); // Europe/Minsk
    add("BZ", 17.50, -88.20); // America/Belize
    add("CA", 49.88, -97.15); // America/Winnipeg
    add("CC", -12.17, 96.92); // Indian/Cocos
    add("CD", -4.30, 15.30); // Africa/Kinshasa
    add("CF", 4.37, 18.58); // Africa/Bangui
    add("CG", -4.27, 15.28); // Africa/Brazzaville
    add("CH", 47.38, 8.53); // Europe/Zurich
    add("CI", 5.32, -4.03); // Africa/Abidjan
    add("CK", -21.23, -159.77); // Pacific/Rarotonga
    add("CL", -33.45, -70.67); // America/Santiago
    add("CM", 4.05, 9.70); // Africa/Douala
    add("CN", 31.23, 121.47); // Asia/Shanghai
    add("CO", 4.60, -74.08); // America/Bogota
    add("CR", 9.93, -84.08); // America/Costa_Rica
    add("CU", 23.13, -82.37); // America/Havana
    add("CV", 14.92, -23.52); // Atlantic/Cape_Verde
    add("CW", 12.18, -69.00); // America/Curacao
    add("CX", -10.42, 105.72); // Indian/Christmas
    add("CY", 35.17, 33.37); // Asia/Nicosia
    add("CZ", 50.08, 14.43); // Europe/Prague
    add("DE", 52.50, 13.37); // Europe/Berlin
    add("DJ", 11.60, 43.15); // Africa/Djibouti
    add("DK", 55.67, 12.58); // Europe/Copenhagen
    add("DM", 15.30, -61.40); // America/Dominica
    add("DO", 18.47, -69.90); // America/Santo_Domingo
    add("DZ", 36.78, 3.05); // Africa/Algiers
    add("EC", -2.17, -79.83); // America/Guayaquil
    add("EE", 59.42, 24.75); // Europe/Tallinn
    add("EG", 30.05, 31.25); // Africa/Cairo
    add("EH", 27.15, -13.20); // Africa/El_Aaiun
    add("ER", 15.33, 38.88); // Africa/Asmara
    add("ES", 40.40, -3.68); // Europe/Madrid
    add("ET", 9.03, 38.70); // Africa/Addis_Ababa
    add("FI", 60.17, 24.97); // Europe/Helsinki
    add("FJ", -18.13, 178.42); // Pacific/Fiji
    add("FK", -51.70, -57.85); // Atlantic/Stanley
    add("FM", 7.42, 151.78); // Pacific/Chuuk
    add("FO", 62.02, -6.77); // Atlantic/Faroe
    add("FR", 48.87, 2.33); // Europe/Paris
    add("GA", 0.38, 9.45); // Africa/Libreville
    add("GB", 51.51, -0.13); // Europe/London
    add("GD", 12.05, -61.75); // America/Grenada
    add("GE", 41.72, 44.82); // Asia/Tbilisi
    add("GF", 4.93, -52.33); // America/Cayenne
    add("GG", 49.45, -2.54); // Europe/Guernsey
    add("GH", 5.55, -0.22); // Africa/Accra
    add("GI", 36.13, -5.35); // Europe/Gibraltar
    add("GL", 64.18, -51.73); // America/Nuuk
    add("GM", 13.47, -16.65); // Africa/Banjul
    add("GN", 9.52, -13.72); // Africa/Conakry
    add("GP", 16.23, -61.53); // America/Guadeloupe
    add("GQ", 3.75, 8.78); // Africa/Malabo
    add("GR", 37.97, 23.72); // Europe/Athens
    add("GS", -54.27, -36.53); // Atlantic/South_Georgia
    add("GT", 14.63, -90.52); // America/Guatemala
    add("GU", 13.47, 144.75); // Pacific/Guam
    add("GW", 11.85, -15.58); // Africa/Bissau
    add("GY", 6.80, -58.17); // America/Guyana
    add("HK", 22.28, 114.15); // Asia/Hong_Kong
    add("HN", 14.10, -87.22); // America/Tegucigalpa
    add("HR", 45.80, 15.97); // Europe/Zagreb
    add("HT", 18.53, -72.33); // America/Port-au-Prince
    add("HU", 47.50, 19.08); // Europe/Budapest
    add("ID", -6.17, 106.80); // Asia/Jakarta
    add("IE", 53.33, -6.25); // Europe/Dublin
    add("IL", 31.78, 35.22); // Asia/Jerusalem
    add("IM", 54.15, -4.47); // Europe/Isle_of_Man
    add("IN", 22.53, 88.37); // Asia/Kolkata
    add("IO", -7.33, 72.42); // Indian/Chagos
    add("IQ", 33.35, 44.42); // Asia/Baghdad
    add("IR", 35.67, 51.43); // Asia/Tehran
    add("IS", 64.15, -21.85); // Atlantic/Reykjavik
    add("IT", 41.90, 12.48); // Europe/Rome
    add("JE", 49.18, -2.11); // Europe/Jersey
    add("JM", 17.97, -76.79); // America/Jamaica
    add("JO", 31.95, 35.93); // Asia/Amman
    add("JP", 35.65, 139.74); // Asia/Tokyo
    add("KE", -1.28, 36.82); // Africa/Nairobi
    add("KG", 42.90, 74.60); // Asia/Bishkek
    add("KH", 11.55, 104.92); // Asia/Phnom_Penh
    add("KI", 1.42, 173.00); // Pacific/Tarawa
    add("KM", -11.68, 43.27); // Indian/Comoro
    add("KN", 17.30, -62.72); // America/St_Kitts
    add("KP", 39.02, 125.75); // Asia/Pyongyang
    add("KR", 37.55, 126.97); // Asia/Seoul
    add("KW", 29.33, 47.98); // Asia/Kuwait
    add("KY", 19.30, -81.38); // America/Cayman
    add("KZ", 43.25, 76.95); // Asia/Almaty
    add("LA", 17.97, 102.60); // Asia/Vientiane
    add("LB", 33.88, 35.50); // Asia/Beirut
    add("LC", 14.02, -61.00); // America/St_Lucia
    add("LI", 47.15, 9.52); // Europe/Vaduz
    add("LK", 6.93, 79.85); // Asia/Colombo
    add("LR", 6.30, -10.78); // Africa/Monrovia
    add("LS", -29.47, 27.50); // Africa/Maseru
    add("LT", 54.68, 25.32); // Europe/Vilnius
    add("LU", 49.60, 6.15); // Europe/Luxembourg
    add("LV", 56.95, 24.10); // Europe/Riga
    add("LY", 32.90, 13.18); // Africa/Tripoli
    add("MA", 33.65, -7.58); // Africa/Casablanca
    add("MC", 43.70, 7.38); // Europe/Monaco
    add("MD", 47.00, 28.83); // Europe/Chisinau
    add("ME", 42.43, 19.27); // Europe/Podgorica
    add("MF", 18.07, -63.08); // America/Marigot
    add("MG", -18.92, 47.52); // Indian/Antananarivo
    add("MH", 7.15, 171.20); // Pacific/Majuro
    add("MK", 41.98, 21.43); // Europe/Skopje
    add("ML", 12.65, -8.00); // Africa/Bamako
    add("MM", 16.78, 96.17); // Asia/Yangon
    add("MN", 47.92, 106.88); // Asia/Ulaanbaatar
    add("MO", 22.20, 113.54); // Asia/Macau
    add("MP", 15.20, 145.75); // Pacific/Saipan
    add("MQ", 14.60, -61.08); // America/Martinique
    add("MR", 18.10, -15.95); // Africa/Nouakchott
    add("MS", 16.72, -62.22); // America/Montserrat
    add("MT", 35.90, 14.52); // Europe/Malta
    add("MU", -20.17, 57.50); // Indian/Mauritius
    add("MV", 4.17, 73.50); // Indian/Maldives
    add("MW", -15.78, 35.00); // Africa/Blantyre
    add("MX", 19.40, -99.15); // America/Mexico_City
    add("MY", 3.17, 101.70); // Asia/Kuala_Lumpur
    add("MZ", -25.97, 32.58); // Africa/Maputo
    add("NA", -22.57, 17.10); // Africa/Windhoek
    add("NC", -22.27, 166.45); // Pacific/Noumea
    add("NE", 13.52, 2.12); // Africa/Niamey
    add("NF", -29.05, 167.97); // Pacific/Norfolk
    add("NG", 6.45, 3.40); // Africa/Lagos
    add("NI", 12.15, -86.28); // America/Managua
    add("NL", 52.37, 4.90); // Europe/Amsterdam
    add("NO", 59.92, 10.75); // Europe/Oslo
    add("NP", 27.72, 85.32); // Asia/Kathmandu
    add("NR", -0.52, 166.92); // Pacific/Nauru
    add("NU", -19.02, -169.92); // Pacific/Niue
    add("NZ", -36.87, 174.77); // Pacific/Auckland
    add("OM", 23.60, 58.58); // Asia/Muscat
    add("PA", 8.97, -79.53); // America/Panama
    add("PE", -12.05, -77.05); // America/Lima
    add("PF", -17.53, -149.57); // Pacific/Tahiti
    add("PG", -9.50, 147.17); // Pacific/Port_Moresby
    add("PH", 14.59, 120.97); // Asia/Manila
    add("PK", 24.87, 67.05); // Asia/Karachi
    add("PL", 52.25, 21.00); // Europe/Warsaw
    add("PM", 47.05, -56.33); // America/Miquelon
    add("PN", -25.07, -130.08); // Pacific/Pitcairn
    add("PR", 18.47, -66.11); // America/Puerto_Rico
    add("PS", 31.50, 34.47); // Asia/Gaza
    add("PT", 38.72, -9.13); // Europe/Lisbon
    add("PW", 7.33, 134.48); // Pacific/Palau
    add("PY", -25.27, -57.67); // America/Asuncion
    add("QA", 25.28, 51.53); // Asia/Qatar
    add("RE", -20.87, 55.47); // Indian/Reunion
    add("RO", 44.43, 26.10); // Europe/Bucharest
    add("RS", 44.83, 20.50); // Europe/Belgrade
    add("RU", 55.76, 37.62); // Europe/Moscow
    add("RW", -1.95, 30.07); // Africa/Kigali
    add("SA", 24.63, 46.72); // Asia/Riyadh
    add("SB", -9.53, 160.20); // Pacific/Guadalcanal
    add("SC", -4.67, 55.47); // Indian/Mahe
    add("SD", 15.60, 32.53); // Africa/Khartoum
    add("SE", 59.33, 18.05); // Europe/Stockholm
    add("SG", 1.28, 103.85); // Asia/Singapore
    add("SH", -15.92, -5.70); // Atlantic/St_Helena
    add("SI", 46.05, 14.52); // Europe/Ljubljana
    add("SJ", 78.00, 16.00); // Arctic/Longyearbyen
    add("SK", 48.15, 17.12); // Europe/Bratislava
    add("SL", 8.50, -13.25); // Africa/Freetown
    add("SM", 43.92, 12.47); // Europe/San_Marino
    add("SN", 14.67, -17.43); // Africa/Dakar
    add("SO", 2.07, 45.37); // Africa/Mogadishu
    add("SR", 5.83, -55.17); // America/Paramaribo
    add("SS", 4.85, 31.62); // Africa/Juba
    add("ST", 0.33, 6.73); // Africa/Sao_Tome
    add("SV", 13.70, -89.20); // America/El_Salvador
    add("SX", 18.05, -63.05); // America/Lower_Princes
    add("SY", 33.50, 36.30); // Asia/Damascus
    add("SZ", -26.30, 31.10); // Africa/Mbabane
    add("TC", 21.47, -71.13); // America/Grand_Turk
    add("TD", 12.12, 15.05); // Africa/Ndjamena
    add("TF", -49.35, 70.22); // Indian/Kerguelen
    add("TG", 6.13, 1.22); // Africa/Lome
    add("TH", 13.75, 100.52); // Asia/Bangkok
    add("TJ", 38.58, 68.80); // Asia/Dushanbe
    add("TK", -9.37, -171.23); // Pacific/Fakaofo
    add("TL", -8.55, 125.58); // Asia/Dili
    add("TM", 37.95, 58.38); // Asia/Ashgabat
    add("TN", 36.80, 10.18); // Africa/Tunis
    add("TO", -21.13, -175.20); // Pacific/Tongatapu
    add("TR", 41.02, 28.97); // Europe/Istanbul
    add("TT", 10.65, -61.52); // America/Port_of_Spain
    add("TV", -8.52, 179.22); // Pacific/Funafuti
    add("TW", 25.05, 121.50); // Asia/Taipei
    add("TZ", -6.80, 39.28); // Africa/Dar_es_Salaam
    add("UA", 50.43, 30.52); // Europe/Kyiv
    add("UG", 0.32, 32.42); // Africa/Kampala
    add("UM", 28.22, -177.37); // Pacific/Midway
    add("US", 41.85, -87.65); // America/Chicago
    add("UY", -34.91, -56.21); // America/Montevideo
    add("UZ", 39.67, 66.80); // Asia/Samarkand
    add("VA", 41.90, 12.45); // Europe/Vatican
    add("VC", 13.15, -61.23); // America/St_Vincent
    add("VE", 10.50, -66.93); // America/Caracas
    add("VG", 18.45, -64.62); // America/Tortola
    add("VI", 18.35, -64.93); // America/St_Thomas
    add("VN", 10.75, 106.67); // Asia/Ho_Chi_Minh
    add("VU", -17.67, 168.42); // Pacific/Efate
    add("WF", -13.30, -176.17); // Pacific/Wallis
    add("WS", -13.83, -171.73); // Pacific/Apia
    add("YE", 12.75, 45.20); // Asia/Aden
    add("YT", -12.78, 45.23); // Indian/Mayotte
    add("ZA", -26.25, 28.00); // Africa/Johannesburg
    add("ZM", -15.42, 28.28); // Africa/Lusaka
    add("ZW", -17.83, 31.05); // Africa/Harare
    add("XK", 42.67, 21.17); // Pristina (not in zone.tab)
  }

  /**
   * Returns {latitude, longitude} for an ISO 3166-1 alpha-2 country code, or null when the code is
   * blank or not in the table. The lookup ignores case. The returned array is a copy.
   */
  public static double[] find(String countryIso) {
    if (countryIso == null) {
      return null;
    }
    double[] point = COORDINATES.get(countryIso.trim().toUpperCase(Locale.ROOT));
    return point == null ? null : point.clone();
  }

  /** The number of countries in the table. */
  public static int size() {
    return COORDINATES.size();
  }
}
