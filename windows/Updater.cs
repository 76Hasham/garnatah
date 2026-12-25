using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Reflection;
using System.Runtime.Serialization;
using System.Runtime.Serialization.Json;
using System.Security.Cryptography;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace Garnatah.Desktop
{
    /// <summary>
    /// Over-the-air updates, like the Android app: reads https://garnatah.site/app/windows.json,
    /// downloads the newer installer, checks its SHA-256, then runs it and restarts Garnatah.
    /// </summary>
    internal static class Updater
    {
        [DataContract]
        private sealed class Info
        {
            [DataMember(Name = "versionName")] public string VersionName { get; set; }
            [DataMember(Name = "url")] public string Url { get; set; }
            [DataMember(Name = "sha256")] public string Sha256 { get; set; }
            [DataMember(Name = "size")] public long Size { get; set; }
            [DataMember(Name = "notes")] public string Notes { get; set; }
        }

        private static bool busy;

        public static string CurrentVersion
        {
            get
            {
                var v = Assembly.GetExecutingAssembly().GetName().Version;
                return v.Major + "." + v.Minor + "." + Math.Max(0, v.Build);
            }
        }

        private static HttpClient Client()
        {
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            var c = new HttpClient { Timeout = TimeSpan.FromMinutes(10) };
            c.DefaultRequestHeaders.UserAgent.ParseAdd("Garnatah-Windows/" + CurrentVersion);
            return c;
        }

        public static async Task CheckAsync(Form owner, bool userAsked)
        {
            if (busy) return;
            busy = true;
            try
            {
                Info info;
                using (var http = Client())
                {
                    var bytes = await http.GetByteArrayAsync(Program.SiteUrl + "/app/windows.json?t=" + DateTime.UtcNow.Ticks);
                    using (var ms = new MemoryStream(bytes))
                        info = (Info)new DataContractJsonSerializer(typeof(Info)).ReadObject(ms);
                }

                if (info == null || string.IsNullOrEmpty(info.VersionName) || !(Version.Parse(info.VersionName) > Version.Parse(CurrentVersion)))
                {
                    if (userAsked) MessageBox.Show(owner, "You have the latest version (" + CurrentVersion + ").", "Garnatah",
                        MessageBoxButtons.OK, MessageBoxIcon.Information);
                    return;
                }

                string notes = string.IsNullOrWhiteSpace(info.Notes) ? "" : "\n\nWhat's new:\n" + info.Notes;
                var answer = MessageBox.Show(owner,
                    "Garnatah " + info.VersionName + " is available (you have " + CurrentVersion + ")." + notes + "\n\nUpdate now? Garnatah will restart.",
                    "Update available", MessageBoxButtons.YesNo, MessageBoxIcon.Information);
                if (answer != DialogResult.Yes) return;

                string url = info.Url ?? "/app/Garnatah-Setup.exe";
                if (url.StartsWith("/")) url = Program.SiteUrl + url;
                if (!url.StartsWith(Program.SiteUrl + "/")) throw new Exception("Refusing an update from outside " + Program.SiteUrl);

                string file = Path.Combine(Path.GetTempPath(), "Garnatah-Setup-" + info.VersionName + ".exe");
                owner.Cursor = Cursors.WaitCursor;
                using (var http = Client())
                using (var src = await http.GetStreamAsync(url))
                using (var dst = File.Create(file))
                    await src.CopyToAsync(dst);
                owner.Cursor = Cursors.Default;

                if (!string.IsNullOrEmpty(info.Sha256) && !string.Equals(Sha256Of(file), info.Sha256, StringComparison.OrdinalIgnoreCase))
                {
                    File.Delete(file);
                    throw new Exception("The download was damaged (checksum mismatch). Please try again.");
                }

                // Silent install over the current version, then Setup starts Garnatah again (/RELAUNCH=1).
                Process.Start(new ProcessStartInfo(file, "/SILENT /SUPPRESSMSGBOXES /NORESTART /CLOSEAPPLICATIONS /RELAUNCH=1") { UseShellExecute = true });
                Application.Exit();
            }
            catch (Exception ex)
            {
                owner.Cursor = Cursors.Default;
                if (userAsked) MessageBox.Show(owner, "Couldn't check for updates.\n\n" + ex.Message, "Garnatah",
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
            finally { busy = false; }
        }

        private static string Sha256Of(string path)
        {
            using (var sha = SHA256.Create())
            using (var f = File.OpenRead(path))
            {
                var sb = new StringBuilder();
                foreach (byte b in sha.ComputeHash(f)) sb.Append(b.ToString("x2"));
                return sb.ToString();
            }
        }
    }
}
