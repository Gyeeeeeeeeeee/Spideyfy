import threading
from kivy.app import App
from kivy.uix.boxlayout import BoxLayout
from kivy.uix.textinput import TextInput
from kivy.uix.button import Button
from kivy.uix.label import Label
from kivy.clock import mainthread
from kivy.utils import platform


def get_dir():
    if platform == "android":
        from android.permissions import request_permissions, Permission
        request_permissions([Permission.WRITE_EXTERNAL_STORAGE,
                             Permission.READ_EXTERNAL_STORAGE])
        return "/storage/emulated/0/Download"
    return "downloads"


def download(url, folder):
    try:
        import yt_dlp
        opts = {
            "outtmpl": f"{folder}/%(title).80s.%(ext)s",
            "format": "best[ext=mp4]/best",
            "noplaylist": True,
        }
        with yt_dlp.YoutubeDL(opts) as ydl:
            ydl.download([url])
        return "Berhasil (video)"
    except Exception:
        pass
    try:
        from gallery_dl import config, job
        config.set((), "base-directory", folder)
        job.DownloadJob(url).run()
        return "Berhasil (foto)"
    except Exception as e:
        return f"Gagal: {e}"


class DownloaderApp(App):
    def build(self):
        root = BoxLayout(orientation="vertical", padding=20, spacing=15)
        self.inp = TextInput(hint_text="Tempel link di sini",
                             multiline=False, size_hint_y=None, height=120)
        btn = Button(text="Download", size_hint_y=None, height=140)
        btn.bind(on_press=self.start)
        self.status = Label(text="Siap", text_size=(600, None))
        root.add_widget(self.inp)
        root.add_widget(btn)
        root.add_widget(self.status)
        return root

    def start(self, *_):
        url = self.inp.text.strip()
        if not url:
            self.status.text = "Link kosong"
            return
        self.status.text = "Mengunduh..."
        folder = get_dir()
        threading.Thread(target=self.run, args=(url, folder), daemon=True).start()

    def run(self, url, folder):
        self.show(download(url, folder))

    @mainthread
    def show(self, msg):
        self.status.text = msg


if __name__ == "__main__":
    DownloaderApp().run()
