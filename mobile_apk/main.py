import json
import os
import random
import ssl
import threading
import traceback
import urllib.error
import urllib.request

try:
    import certifi
except ImportError:
    certifi = None

from kivy.app import App
from kivy.clock import Clock
from kivy.core.window import Window
from kivy.metrics import dp, sp
from kivy.uix.boxlayout import BoxLayout
from kivy.uix.button import Button
from kivy.uix.label import Label
from kivy.uix.scrollview import ScrollView
from kivy.uix.textinput import TextInput

if os.name == "nt":
    Window.size = (430, 820)

DISCORD_API_BASE = "https://discord.com/api/v10"


def parse_tokens(raw_text):
    """Parse newline- or comma-separated Discord tokens."""
    items = raw_text.replace(",", "\n").splitlines()
    seen = []
    for item in items:
        tok = item.strip()
        if tok and tok not in seen:
            seen.append(tok)
    return seen


def parse_channel_ids(raw_text):
    """Parse comma- or whitespace-separated Discord channel IDs into ints."""
    tokens_raw = raw_text.replace(",", " ").split()
    parsed = []
    invalid = []
    for item in tokens_raw:
        if item.isdigit():
            cid = int(item)
            if cid not in parsed:
                parsed.append(cid)
        elif item:
            invalid.append(item)
    return parsed, invalid


def parse_cooldown(raw_cooldown):
    """Parse non-negative seconds or min-max range (e.g. '5' or '5-10')."""
    text = str(raw_cooldown).strip()
    if not text:
        raise ValueError("Cooldown cannot be empty.")
    if "-" in text:
        parts = [p.strip() for p in text.split("-", 1)]
        c_min, c_max = float(parts[0]), float(parts[1])
        if c_min < 0 or c_max < 0 or c_min > c_max:
            raise ValueError("Invalid cooldown range (e.g. 5-10).")
        return c_min, c_max
    c_min = float(text)
    if c_min < 0:
        raise ValueError("Cooldown must be >= 0.")
    return c_min, c_min


def parse_count(raw_count):
    """Parse message count >= 0 (0 = unlimited)."""
    count = int(str(raw_count).strip())
    if count < 0:
        raise ValueError("Count must be >= 0.")
    return count


def escape_markup(text):
    """Escape Kivy markup brackets so raw messages/errors render safely."""
    return str(text).replace("&", "&amp;").replace("[", "&bl;").replace("]", "&br;")


class HulkSenderApp(App):
    def build(self):
        try:
            return self._build_ui()
        except Exception:
            err_text = escape_markup(traceback.format_exc())
            scroll = ScrollView()
            lbl = Label(
                text=f"[color=#ef4444][Startup Error][/color]\n{err_text}",
                markup=True,
                size_hint_y=None,
                halign="left",
                valign="top",
            )
            lbl.bind(width=lambda inst, val: setattr(inst, "text_size", (val, None)))
            lbl.bind(texture_size=lambda inst, val: setattr(inst, "height", val[1]))
            scroll.add_widget(lbl)
            return scroll

    def _build_ui(self):
        self.title = "HULK Multi-Account Sender"
        Window.softinput_mode = "below_target"
        Window.clearcolor = (0.043, 0.059, 0.078, 1)

        self.stop_event = threading.Event()
        self.worker_thread = None
        self.log_lines = []

        root = BoxLayout(orientation="vertical", padding=dp(12), spacing=dp(8))

        # --- HULK Header ---
        header = BoxLayout(orientation="vertical", size_hint_y=None, height=dp(86), spacing=dp(2))
        hulk_title = Label(
            text="[b][color=#4ade80]H U L K[/color][/b]",
            markup=True,
            font_size=sp(34),
            size_hint_y=None,
            height=dp(44),
        )
        subtitle = Label(
            text=(
                "[b][color=#ef4444]*[/color] "
                "[color=#facc15]H[/color][color=#4ade80]U[/color][color=#22d3ee]L[/color][color=#e879f9]K[/color] "
                "[color=#38bdf8]M[/color][color=#a3e635]U[/color][color=#fbbf24]L[/color][color=#f472b6]T[/color][color=#60a5fa]I[/color]"
                "[color=#fb923c]-[/color][color=#4ade80]S[/color][color=#22d3ee]E[/color][color=#facc15]N[/color][color=#c084fc]D[/color][color=#38bdf8]E[/color][color=#4ade80]R[/color] "
                "[color=#ef4444]*[/color][/b]"
            ),
            markup=True,
            font_size=sp(13),
            size_hint_y=None,
            height=dp(22),
        )
        divider = Label(
            text="[color=#22d3ee]==============================[/color]",
            markup=True,
            font_size=sp(11),
            size_hint_y=None,
            height=dp(16),
        )
        header.add_widget(hulk_title)
        header.add_widget(subtitle)
        header.add_widget(divider)
        root.add_widget(header)

        # --- Scrollable Form ---
        form_scroll = ScrollView(size_hint=(1, 0.56))
        form = BoxLayout(orientation="vertical", size_hint_y=None, spacing=dp(6))
        form.bind(minimum_height=form.setter("height"))

        self.tokens_input = self._add_field(
            form,
            "[b][color=#22d3ee]Discord Tokens[/color][/b] [color=#94a3b8](one per line)[/color]",
            "Paste token(s) here...",
            multiline=True,
            height=dp(78),
        )
        self.channels_input = self._add_field(
            form,
            "[b][color=#38bdf8]Channel IDs[/color][/b] [color=#94a3b8](comma or space separated)[/color]",
            "e.g. 1496825695081336942, 1462871779679801385",
            multiline=False,
            height=dp(42),
        )
        self.message_input = self._add_field(
            form,
            "[b][color=#facc15]Message Text[/color][/b]",
            "Enter message or <:emoji:id>...",
            multiline=True,
            height=dp(62),
        )

        row_box = BoxLayout(orientation="horizontal", size_hint_y=None, height=dp(66), spacing=dp(8))
        left_col = BoxLayout(orientation="vertical", spacing=dp(3))
        left_col.add_widget(
            Label(
                text="[b][color=#f472b6]Cooldown (sec)[/color][/b]",
                markup=True,
                font_size=sp(12),
                halign="left",
                valign="middle",
                size_hint_y=None,
                height=dp(20),
            )
        )
        self.cooldown_input = TextInput(
            text="5",
            hint_text="5 or 5-10",
            multiline=False,
            background_color=(0.11, 0.14, 0.19, 1),
            foreground_color=(1, 1, 1, 1),
            cursor_color=(0.29, 0.87, 0.5, 1),
            font_size=sp(14),
            padding=[dp(10), dp(10)],
        )
        left_col.add_widget(self.cooldown_input)

        right_col = BoxLayout(orientation="vertical", spacing=dp(3))
        right_col.add_widget(
            Label(
                text="[b][color=#a3e635]Count / Bot (0=inf)[/color][/b]",
                markup=True,
                font_size=sp(12),
                halign="left",
                valign="middle",
                size_hint_y=None,
                height=dp(20),
            )
        )
        self.count_input = TextInput(
            text="2",
            hint_text="0 for unlimited",
            multiline=False,
            input_filter="int",
            background_color=(0.11, 0.14, 0.19, 1),
            foreground_color=(1, 1, 1, 1),
            cursor_color=(0.29, 0.87, 0.5, 1),
            font_size=sp(14),
            padding=[dp(10), dp(10)],
        )
        right_col.add_widget(self.count_input)

        row_box.add_widget(left_col)
        row_box.add_widget(right_col)
        form.add_widget(row_box)

        form_scroll.add_widget(form)
        root.add_widget(form_scroll)

        # --- Controls ---
        btn_row = BoxLayout(orientation="horizontal", size_hint_y=None, height=dp(44), spacing=dp(8))
        self.start_btn = Button(
            text="START",
            bold=True,
            background_normal="",
            background_color=(0.13, 0.77, 0.37, 1),
            color=(0.04, 0.08, 0.05, 1),
            font_size=sp(14),
        )
        self.start_btn.bind(on_release=self.on_start_pressed)

        self.stop_btn = Button(
            text="STOP",
            bold=True,
            disabled=True,
            background_normal="",
            background_color=(0.94, 0.27, 0.27, 1),
            color=(1, 1, 1, 1),
            font_size=sp(14),
        )
        self.stop_btn.bind(on_release=self.on_stop_pressed)

        self.clear_btn = Button(
            text="CLEAR",
            bold=True,
            size_hint_x=0.65,
            background_normal="",
            background_color=(0.2, 0.25, 0.33, 1),
            color=(1, 1, 1, 1),
            font_size=sp(13),
        )
        self.clear_btn.bind(on_release=lambda *_: self._clear_logs())

        btn_row.add_widget(self.start_btn)
        btn_row.add_widget(self.stop_btn)
        btn_row.add_widget(self.clear_btn)
        root.add_widget(btn_row)

        # --- Live Output Log ---
        self.log_scroll = ScrollView(size_hint=(1, 0.34))
        self.log_label = Label(
            text="[color=#94a3b8]Ready. Fill in fields above and tap START.[/color]",
            markup=True,
            font_size=sp(12),
            size_hint_y=None,
            halign="left",
            valign="top",
            padding=(dp(6), dp(6)),
        )
        self.log_label.bind(width=lambda inst, val: setattr(inst, "text_size", (val, None)))
        self.log_label.bind(texture_size=lambda inst, val: setattr(inst, "height", max(val[1], dp(120))))
        self.log_scroll.add_widget(self.log_label)
        root.add_widget(self.log_scroll)

        self._load_saved_state()
        return root

    def _add_field(self, parent, title_markup, hint, multiline, height):
        lbl = Label(
            text=title_markup,
            markup=True,
            font_size=sp(12),
            halign="left",
            valign="middle",
            size_hint_y=None,
            height=dp(20),
        )
        lbl.bind(width=lambda inst, val: setattr(inst, "text_size", (val, None)))
        inp = TextInput(
            hint_text=hint,
            multiline=multiline,
            size_hint_y=None,
            height=height,
            background_color=(0.11, 0.14, 0.19, 1),
            foreground_color=(1, 1, 1, 1),
            cursor_color=(0.29, 0.87, 0.5, 1),
            font_size=sp(13),
            padding=[dp(10), dp(8)],
        )
        parent.add_widget(lbl)
        parent.add_widget(inp)
        return inp

    def _state_path(self):
        return os.path.join(self.user_data_dir, "hulk_state.json")

    def _load_saved_state(self):
        path = self._state_path()
        if not os.path.exists(path):
            return
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
            self.tokens_input.text = data.get("tokens", "")
            self.channels_input.text = data.get("channels", "")
            self.message_input.text = data.get("message", "")
            self.cooldown_input.text = data.get("cooldown", "5")
            self.count_input.text = data.get("count", "2")
        except Exception:
            pass

    def _save_state(self):
        try:
            os.makedirs(self.user_data_dir, exist_ok=True)
            with open(self._state_path(), "w", encoding="utf-8") as f:
                json.dump(
                    {
                        "tokens": self.tokens_input.text,
                        "channels": self.channels_input.text,
                        "message": self.message_input.text,
                        "cooldown": self.cooldown_input.text,
                        "count": self.count_input.text,
                    },
                    f,
                )
        except Exception:
            pass

    def _clear_logs(self):
        self.log_lines = []
        self.log_label.text = ""

    def append_log(self, markup_line):
        def _update(_dt):
            self.log_lines.append(markup_line)
            if len(self.log_lines) > 120:
                self.log_lines = self.log_lines[-120:]
            self.log_label.text = "\n".join(self.log_lines)
            self.log_scroll.scroll_y = 0

        Clock.schedule_once(_update, 0)

    def _set_running_ui(self, running):
        def _update(_dt):
            self.start_btn.disabled = running
            self.stop_btn.disabled = not running

        Clock.schedule_once(_update, 0)

    def on_start_pressed(self, _instance):
        if self.worker_thread and self.worker_thread.is_alive():
            return

        tokens = parse_tokens(self.tokens_input.text)
        if not tokens:
            self.append_log("[color=#ef4444][Error][/color] Enter at least one Discord token.")
            return

        target_channels, invalid_channels = parse_channel_ids(self.channels_input.text)
        if invalid_channels or not target_channels:
            self.append_log("[color=#ef4444][Error][/color] Enter valid numeric channel ID(s).")
            return

        message_text = self.message_input.text.strip()
        if not message_text:
            self.append_log("[color=#ef4444][Error][/color] Message text cannot be empty.")
            return

        try:
            c_min, c_max = parse_cooldown(self.cooldown_input.text)
            msg_count = parse_count(self.count_input.text)
        except ValueError as e:
            self.append_log(f"[color=#ef4444][Error][/color] {escape_markup(e)}")
            return

        self._save_state()
        self.stop_event.clear()
        self._set_running_ui(True)

        count_label = "unlimited" if msg_count == 0 else str(msg_count)
        self.append_log(
            f"[b][color=#4ade80][Config][/color][/b] "
            f"[color=#22d3ee]Tokens: {len(tokens)}[/color] | "
            f"[color=#38bdf8]Channels: {len(target_channels)}[/color] | "
            f"[color=#f472b6]Cooldown: {c_min}-{c_max}s[/color] | "
            f"[color=#facc15]Count: {count_label}[/color]"
        )

        self.worker_thread = threading.Thread(
            target=self._run_all_tokens,
            args=(tokens, target_channels, message_text, c_min, c_max, msg_count),
            daemon=True,
        )
        self.worker_thread.start()

    def on_stop_pressed(self, _instance):
        self.stop_event.set()
        self.append_log("[color=#fb923c][Stop][/color] Stopping workers...")

    def _run_all_tokens(self, tokens, target_channels, message_text, c_min, c_max, msg_count):
        threads = []
        for idx, token in enumerate(tokens):
            if self.stop_event.is_set():
                break
            if idx > 0 and self.stop_event.wait(random.uniform(2, 5)):
                break
            t = threading.Thread(
                target=self._run_single_token,
                args=(token, idx, target_channels, message_text, c_min, c_max, msg_count),
                daemon=True,
            )
            threads.append(t)
            t.start()

        for t in threads:
            t.join()

        self.append_log(
            "\n[b][color=#22d3ee]==========================[/color]\n"
            "   [color=#facc15]*[/color]  [color=#38bdf8]DEV[/color] [color=#f472b6]BY[/color] [color=#4ade80]HULK[/color]  [color=#facc15]*[/color]\n"
            "[color=#22d3ee]==========================[/color][/b]"
        )
        self._set_running_ui(False)

    def _http_json(self, method, url, token, ssl_ctx, payload=None):
        """Send an HTTPS JSON request to Discord REST API using stdlib urllib."""
        headers = {
            "Authorization": token,
            "Content-Type": "application/json",
            "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36",
        }
        data = json.dumps(payload).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=15, context=ssl_ctx) as resp:
                raw = resp.read().decode("utf-8", errors="ignore")
                return resp.status, (json.loads(raw) if raw else {})
        except urllib.error.HTTPError as err:
            raw = err.read().decode("utf-8", errors="ignore")
            try:
                body = json.loads(raw) if raw else {}
            except Exception:
                body = {}
            return err.code, body

    def _run_single_token(self, token, index, target_channels, message_text, c_min, c_max, msg_count):
        if certifi is not None:
            ssl_ctx = ssl.create_default_context(cafile=certifi.where())
        else:
            ssl_ctx = ssl.create_default_context()

        try:
            status, user_data = self._http_json("GET", f"{DISCORD_API_BASE}/users/@me", token, ssl_ctx)
        except Exception as e:
            self.append_log(f"[color=#ef4444][Login Error][/color] Token Index {index} network error: {escape_markup(e)}")
            return

        if status == 401:
            self.append_log(f"[color=#ef4444][Login Error][/color] Token Index {index} is invalid.")
            return
        if status != 200:
            self.append_log(f"[color=#ef4444][Login Error][/color] Token Index {index} failed (HTTP {status}).")
            return

        username = escape_markup(user_data.get("username", f"Bot-{index}"))
        self.append_log(
            f"[color=#4ade80][{username}][/color] [color=#86efac]Logged in successfully.[/color] (Index: {index})"
        )

        sent = 0
        channel_idx = 0
        consecutive_failures = 0
        limit_label = "unlimited" if msg_count == 0 else str(msg_count)

        while not self.stop_event.is_set() and (msg_count == 0 or sent < msg_count):
            cid = target_channels[channel_idx % len(target_channels)]
            channel_idx += 1

            try:
                status, body = self._http_json(
                    "POST",
                    f"{DISCORD_API_BASE}/channels/{cid}/messages",
                    token,
                    ssl_ctx,
                    payload={"content": message_text},
                )
                if status in (200, 201):
                    sent += 1
                    consecutive_failures = 0
                    self.append_log(
                        f"[color=#22d3ee][{username}][/color] "
                        f"[color=#4ade80]Sent ({sent}/{limit_label})[/color] "
                        f"to [color=#facc15]{cid}[/color]: {escape_markup(message_text[:28])}"
                    )
                elif status == 429:
                    consecutive_failures += 1
                    retry_after = float(body.get("retry_after", 5))
                    self.append_log(
                        f"[color=#facc15][{username}][/color] Rate limited in {cid}. Waiting {retry_after:.1f}s..."
                    )
                    if self.stop_event.wait(retry_after):
                        break
                    continue
                else:
                    consecutive_failures += 1
                    self.append_log(
                        f"[color=#ef4444][{username}][/color] Send error in {cid}: HTTP {status}"
                    )
            except Exception as e:
                consecutive_failures += 1
                self.append_log(
                    f"[color=#ef4444][{username}][/color] Network error in {cid}: {escape_markup(e)}"
                )

            if msg_count > 0 and sent >= msg_count:
                break

            if consecutive_failures >= len(target_channels):
                self.append_log(
                    f"[color=#facc15][{username}][/color] All target channels failed; pausing 30s..."
                )
                consecutive_failures = 0
                if self.stop_event.wait(30):
                    break
                continue

            delay = c_min if c_min == c_max else random.uniform(c_min, c_max)
            if delay > 0 and self.stop_event.wait(delay):
                break

        self.append_log(
            f"[b][color=#4ade80][{username}] Finished sending {sent} message(s).[/color][/b]"
        )


if __name__ == "__main__":
    HulkSenderApp().run()
