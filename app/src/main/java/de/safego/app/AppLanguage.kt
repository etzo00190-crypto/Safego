package de.safego.app

import android.content.Context
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Lightweight app-language preference. German follows the device locale by default;
 * users can switch to English manually in the More tab.
 */
object AppLanguage {
    private const val PREFS = "safego_settings"
    private const val KEY = "app_language"
    var isEnglish by mutableStateOf(false)
        private set

    private val english = mapOf(
        "Schön, dass du da bist!" to "Welcome!",
        "Dein Begleiter für unterwegs." to "Your companion on the go.",
        "SICHER UNTERWEGS. ZUSAMMEN." to "SAFER TOGETHER. EVERYWHERE.",
        "Sicherheitsstatus" to "Safety status",
        "Schutzmodus ausgeschaltet" to "Protection mode is off",
        "Schutzmodus einschalten" to "Enable protection mode",
        "Schutzmodus ausschalten" to "Turn off protection mode",
        "Dein Notfallkontakt" to "Your emergency contact",
        "Noch kein Notfallkontakt gespeichert." to "No emergency contact saved yet.",
        "Notfallkontakt hinzufügen" to "Add emergency contact",
        "Nummer ändern" to "Change number",
        "GPS / Standort" to "GPS / Location",
        "Standortberechtigung fehlt" to "Location permission missing",
        "Standortsignal stabil" to "Location signal is stable",
        "Standort wird gesucht" to "Searching for location",
        "Standort am Handy ausgeschaltet" to "Location is turned off on this phone",
        "Freigabe eingeschaltet" to "Sharing enabled",
        "Nicht eingeschaltet" to "Not enabled",
        "Telefonnummer hinterlegt" to "Phone number saved",
        "Noch keine Nummer hinterlegt" to "No phone number saved",
        "Läuft im Hintergrund" to "Running in the background",
        "Kein kompatibler Schritt-Sensor" to "No compatible step sensor",
        "Berechtigung fehlt" to "Permission missing",
        "Berechtigung vorhanden" to "Permission granted",
        "Einblenden erlaubt" to "Overlay permission granted",
        "Einblenden nicht erlaubt" to "Overlay permission not granted",
        "Wichtige Funktionen und Berechtigungen auf einen Blick." to "An overview of important features and permissions.",
        "Alle angezeigten Berechtigungen und Funktionen sind bereit." to "All displayed permissions and features are ready.",
        "Standort jetzt prüfen" to "Check location now",
        "Standort erlauben" to "Allow location",
        "Standort gefunden" to "Location found",
        "Anzeige über anderen Apps erlauben" to "Allow display over other apps",
        "App-Einstellungen öffnen (Akku)" to "Open app settings (battery)",
        "Warnanzeige testen" to "Test warning display",
        "Datenschutz" to "Privacy",
        "Impressum" to "Legal notice",
        "Schließen" to "Close",
        "Löschen" to "Delete",
        "Abmelden" to "Sign out",
        "Standortstatus wird geladen …" to "Loading location status …",
        "Noch nicht geprüft" to "Not checked yet",
        "Familienverbindung wird geladen …" to "Loading family connection …",
        "Keine aktuelle Standortübertragung bestätigt. SafeguardX wartet auf einen neuen GPS-Fix." to "No current location update confirmed. SafeguardX is waiting for a new GPS fix.",
        "Noch keine Familienkopplung für dieses Elternkonto gefunden." to "No family link found for this parent account yet.",
        "Noch kein Familienmitglied verbunden." to "No family member connected yet.",
        "Familienstatus momentan nicht abrufbar." to "Family status is currently unavailable.",
        "Familienmitglied verbunden" to "Family member connected",
        "Noch nicht verbunden" to "Not connected yet",
        "Familienstatus aktualisiert." to "Family status updated.",
        "Es ist noch kein Familienmitglied verbunden." to "No family member is connected yet.",
        "Familienstatus aktualisieren" to "Refresh family status",
        "Standortübertragung" to "Location sharing",
        "Standortfreigabe ausgeschaltet" to "Location sharing is off",
        "● Standort wird übertragen" to "● Location is being shared",
        "● Verbindung unterbrochen – erneuter Versuch läuft" to "● Connection interrupted – retrying",
        "● Verbindung wird hergestellt …" to "● Connecting …",
        "Standortfreigabe wird gestartet …" to "Starting location sharing …",
        "Standort jetzt aktualisieren" to "Update location now",
        "Kinderstandort auf Karte öffnen" to "Open child's location on map",
        "Familien-Standort" to "Family location",
        "Ein Abo für 1 Elternteil + 1 Kind. Das Kind benötigt ein eigenes kostenloses SafeguardX-Konto, aber kein zweites Premium-Abo." to "One subscription for 1 parent + 1 child. The child needs their own free SafeguardX account, but no second Premium subscription.",
        "Käufe wiederherstellen" to "Restore purchases",
        "Premium-Status prüfen" to "Check Premium status",
        "Verbindungscode erstellen" to "Create pairing code",
        "Verbindungscode vom Kinder-Gerät" to "Pairing code from child's device",
        "Kinderkonto verbinden" to "Connect child account",
        "Standort teilen" to "Share location",
        "Freigabe beenden" to "Stop sharing",
        "Standort ansehen" to "View location",
        "Familienkopplung aufheben" to "Remove family link",
        "SafeguardX-Konto endgültig löschen" to "Permanently delete SafeguardX account",
        "Konto endgültig löschen?" to "Delete account permanently?",
        "Familienkopplung aufheben?" to "Remove family link?",
        "SAFEGO-Konto erstellen" to "Create SafeguardX account",
        "Erstelle hier dein Konto. Danach kannst du dich im Elternbereich anmelden und Familienmitglieder verbinden." to "Create your account here. Then sign in in the parent area and connect family members.",
        "E-Mail" to "Email",
        "Passwort (mindestens 6 Zeichen)" to "Password (at least 6 characters)",
        "Konto wird erstellt …" to "Creating account …",
        "Konto erstellt" to "Account created",
        "Konto erstellen" to "Create account",
        "Bitte warten …" to "Please wait …",
        "SOS-Alarm starten" to "Start SOS alarm",
        "Alarm stoppen" to "Stop alarm",
        "112 wählen" to "Call 112",
        "Notfallkontakt anrufen" to "Call emergency contact",
        "Standort per SMS senden" to "Send location by SMS",
        "Bei akuter Gefahr wähle 112. Du kannst deinen Notfallkontakt anrufen oder eine SMS mit deinem Standort vorbereiten. SafeguardX öffnet dafür die passende App; du bestätigst Anruf oder Versand selbst." to "In an emergency, call 112. You can call your emergency contact or prepare an SMS with your location. SafeguardX opens the relevant app; you confirm the call or sending yourself.",
        "Standort-SMS" to "Location SMS",
        "Bitte melde dich zuerst im Reiter Familie mit deinem SafeguardX-Konto an. Dein Anmeldestatus gilt anschließend auch hier für die Abo-Verwaltung." to "Please sign in with your SafeguardX account in the Family tab first. Your sign-in status will also apply here to subscription management.",
        "Standortfreigabe eingeschaltet. Der Standort wird jetzt auch ohne Schutzmodus im Hintergrund geteilt." to "Location sharing enabled. Your location is now shared in the background even without protection mode.",
        "Standortfreigabe nicht aktiviert: SafeguardX benötigt die Standortberechtigung." to "Location sharing not enabled: SafeguardX needs location permission.",
        "Wer richtet SafeguardX ein?" to "Who is setting up SafeguardX?",
        "Wähle aus, welches Gerät du gerade einrichtest. Die Auswahl kannst du später ändern." to "Choose which device you are setting up. You can change this later.",
        "Eltern-Gerät: Erstelle ein Elternkonto. Danach gibst du hier den Verbindungscode vom Kinder-Gerät ein." to "Parent device: Create a parent account. Then enter the pairing code from the child's device here.",
        "Kinder-Gerät: Erstelle ein eigenes kostenloses Konto. Danach erzeugst du einen Verbindungscode für dein Elternteil." to "Child device: Create your own free account. Then generate a pairing code for your parent.",
        "Wähle Elternteil oder Kind, um die passenden Einrichtungsschritte zu sehen." to "Choose parent or child to see the relevant setup steps.",
        "Deine Familie" to "Your family",
        "Angemeldet. Dieses Konto kann jetzt koppeln oder einen Standort freigeben." to "Signed in. This account can now pair or share a location.",
        "Abgemeldet. Die serverseitige Standortfreigabe wurde beendet." to "Signed out. Server-side location sharing has been stopped.",
        "Familienkopplung wurde aufgehoben." to "Family link removed.",
        "Es wurde keine aktive Familienkopplung gefunden." to "No active family link found."
    )

    fun initialize(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        isEnglish = saved?.let { it == "en" } ?: Locale.getDefault().language.equals("en", ignoreCase = true)
    }

    fun setLanguage(context: Context, language: String) {
        isEnglish = language == "en"
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language).apply()
    }

    fun text(german: String): String = if (isEnglish) english[german] ?: german else german
}
