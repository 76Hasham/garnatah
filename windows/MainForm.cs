using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace Garnatah.Desktop
{
    /// <summary>The app window: Garnatah's website in an Edge WebView2, with Windows niceties around it.</summary>
    internal sealed class MainForm : Form
    {
        private const int CMD_RELOAD = 0x1001, CMD_UPDATES = 0x1002, CMD_ABOUT = 0x1003;

        private readonly WebView2 web = new WebView2();
        private readonly string dataDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Garnatah");
        private readonly string startUrl = Program.SiteUrl + "/drive";

        public MainForm()
        {
            Text = "Garnatah";
            BackColor = Color.FromArgb(10, 10, 11);      // same black as the site, so there's no white flash
            MinimumSize = new Size(420, 520);
            StartPosition = FormStartPosition.Manual;
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }
            WindowPlacement.Restore(this, dataDir);

            web.Dock = DockStyle.Fill;
            web.DefaultBackgroundColor = BackColor;
            Controls.Add(web);

            Load += async (s, e) => await StartWebView();
            FormClosing += (s, e) => WindowPlacement.Save(this, dataDir);
            Shown += (s, e) => _ = CheckUpdatesLater();
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            // Extra items in the window menu (right-click the title bar, or Alt+Space).
            IntPtr menu = NativeMethods.GetSystemMenu(Handle, false);
            NativeMethods.AppendMenu(menu, NativeMethods.MF_SEPARATOR, 0, null);
            NativeMethods.AppendMenu(menu, NativeMethods.MF_STRING, CMD_RELOAD, "Reload\tCtrl+R");
            NativeMethods.AppendMenu(menu, NativeMethods.MF_STRING, CMD_UPDATES, "Check for updates");
            NativeMethods.AppendMenu(menu, NativeMethods.MF_STRING, CMD_ABOUT, "About Garnatah");
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == Program.WM_SHOWME)
            {
                if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
                Show(); Activate(); NativeMethods.SetForegroundWindow(Handle);
                return;
            }
            if (m.Msg == NativeMethods.WM_SYSCOMMAND)
            {
                switch ((int)m.WParam & 0xFFFF)
                {
                    case CMD_RELOAD: web.CoreWebView2?.Reload(); return;
                    case CMD_UPDATES: _ = Updater.CheckAsync(this, true); return;
                    case CMD_ABOUT: ShowAbout(); return;
                }
            }
            base.WndProc(ref m);
        }

        private async Task StartWebView()
        {
            try
            {
                Directory.CreateDirectory(dataDir);
                var env = await CoreWebView2Environment.CreateAsync(null, Path.Combine(dataDir, "WebView2"));
                await web.EnsureCoreWebView2Async(env);
            }
            catch (WebView2RuntimeNotFoundException)
            {
                var r = MessageBox.Show(this,
                    "Garnatah needs the Microsoft Edge WebView2 Runtime, which is built into Windows 10 and 11 but seems to be missing here.\n\nOpen the download page now?",
                    "Garnatah", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
                if (r == DialogResult.Yes) OpenExternal("https://developer.microsoft.com/microsoft-edge/webview2/");
                Close();
                return;
            }

            var core = web.CoreWebView2;
            var s = core.Settings;
            s.UserAgent = s.UserAgent + " Garnatah-Windows/" + Updater.CurrentVersion;   // shows as "Garnatah app on Windows" in Account → Sessions
            s.AreDevToolsEnabled = false;
            s.IsStatusBarEnabled = false;
            s.IsZoomControlEnabled = true;
            s.AreBrowserAcceleratorKeysEnabled = true;    // Ctrl+F, Ctrl+P, F5 etc. still work

            core.DocumentTitleChanged += (o, e) =>
            {
                string t = core.DocumentTitle;
                Text = string.IsNullOrWhiteSpace(t) || t.StartsWith("http") ? "Garnatah" : t.Replace("Garnatah — ", "Garnatah · ");
            };

            // Only garnatah.site opens inside the app. Everything else goes to the normal web browser.
            core.NavigationStarting += (o, e) =>
            {
                if (!IsOurs(e.Uri)) { e.Cancel = true; OpenExternal(e.Uri); }
            };
            core.NewWindowRequested += (o, e) =>
            {
                e.Handled = true;
                if (IsOurs(e.Uri)) core.Navigate(e.Uri); else OpenExternal(e.Uri);
            };

            // Offline / server unreachable: show a friendly page with a Retry button.
            core.NavigationCompleted += (o, e) =>
            {
                if (!e.IsSuccess && e.WebErrorStatus != CoreWebView2WebErrorStatus.OperationCanceled)
                    core.NavigateToString(OfflinePage(e.WebErrorStatus.ToString()));
            };
            core.WebMessageReceived += (o, e) =>
            {
                if (e.TryGetWebMessageAsString() == "retry") core.Navigate(startUrl);
            };

            // The clipboard page's "Paste & send" may read the clipboard; nothing else gets extra permissions.
            core.PermissionRequested += (o, e) =>
            {
                if (IsOurs(e.Uri) && e.PermissionKind == CoreWebView2PermissionKind.ClipboardRead)
                    e.State = CoreWebView2PermissionState.Allow;
                else if (e.PermissionKind != CoreWebView2PermissionKind.ClipboardRead)
                    e.State = CoreWebView2PermissionState.Deny;
            };

            // Ctrl+R reloads, like a browser.
            web.KeyDown += (o, e) => { if (e.Control && e.KeyCode == Keys.R) core.Reload(); };

            core.Navigate(startUrl);
        }

        private static bool IsOurs(string uri)
        {
            if (string.IsNullOrEmpty(uri)) return true;
            if (uri.StartsWith("about:") || uri.StartsWith("data:") || uri.StartsWith("blob:")) return true;
            return Uri.TryCreate(uri, UriKind.Absolute, out var u) && u.Scheme == "https" &&
                   (u.Host == Program.SiteHost || u.Host.EndsWith("." + Program.SiteHost));
        }

        public static void OpenExternal(string uri)
        {
            if (!Uri.TryCreate(uri, UriKind.Absolute, out var u)) return;
            if (u.Scheme != "https" && u.Scheme != "http" && u.Scheme != "mailto") return;   // never launch other protocols
            try { Process.Start(new ProcessStartInfo(u.AbsoluteUri) { UseShellExecute = true }); } catch { }
        }

        private void ShowAbout()
        {
            MessageBox.Show(this,
                "Garnatah for Windows " + Updater.CurrentVersion + "\n\nYour private cloud drive: " + Program.SiteUrl +
                "\n\nولا غالب إلا الله",
                "About Garnatah", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }

        private async Task CheckUpdatesLater()
        {
            await Task.Delay(8000);
            await Updater.CheckAsync(this, false);
        }

        private static string OfflinePage(string why) =>
            "<!DOCTYPE html><html><head><meta charset='utf-8'><style>" +
            "body{margin:0;height:100vh;display:grid;place-items:center;background:#0a0a0b;color:#e8e6ea;font:15px 'Segoe UI',sans-serif;text-align:center}" +
            "h1{font-size:22px;margin:0 0 8px}p{color:#9a96a0;margin:0 0 22px}" +
            "button{background:#c9367f;color:#fff;border:0;border-radius:10px;padding:11px 26px;font:600 15px 'Segoe UI';cursor:pointer}" +
            "button:hover{background:#b52a6f}small{display:block;margin-top:18px;color:#5d5a63}</style></head><body><div>" +
            "<h1>Can't reach Garnatah</h1><p>Check your internet connection, then try again.</p>" +
            "<button onclick=\"window.chrome.webview.postMessage('retry')\">Try again</button>" +
            "<small>" + System.Net.WebUtility.HtmlEncode(why) + "</small></div></body></html>";
    }

    /// <summary>Remembers the window's size, position and maximised state between runs.</summary>
    internal static class WindowPlacement
    {
        private static string FileIn(string dir) => Path.Combine(dir, "window.txt");

        public static void Restore(Form f, string dir)
        {
            var fallback = new Rectangle(0, 0, 1200, 800);
            try
            {
                string[] p = File.ReadAllText(FileIn(dir)).Split(',');
                var r = new Rectangle(int.Parse(p[0]), int.Parse(p[1]), int.Parse(p[2]), int.Parse(p[3]));
                bool visible = false;
                foreach (var s in Screen.AllScreens) if (s.WorkingArea.IntersectsWith(r)) visible = true;
                if (!visible || r.Width < 420 || r.Height < 520) throw new Exception();
                f.Bounds = r;
                if (p.Length > 4 && p[4] == "max") f.WindowState = FormWindowState.Maximized;
            }
            catch
            {
                var wa = Screen.PrimaryScreen.WorkingArea;
                fallback.Width = Math.Min(fallback.Width, wa.Width - 40);
                fallback.Height = Math.Min(fallback.Height, wa.Height - 40);
                fallback.X = wa.X + (wa.Width - fallback.Width) / 2;
                fallback.Y = wa.Y + (wa.Height - fallback.Height) / 2;
                f.Bounds = fallback;
            }
        }

        public static void Save(Form f, string dir)
        {
            try
            {
                Directory.CreateDirectory(dir);
                var r = f.WindowState == FormWindowState.Normal ? f.Bounds : f.RestoreBounds;
                File.WriteAllText(FileIn(dir), string.Join(",", r.X, r.Y, r.Width, r.Height,
                    f.WindowState == FormWindowState.Maximized ? "max" : "normal"));
            }
            catch { }
        }
    }
}
