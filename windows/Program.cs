using System;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

namespace Garnatah.Desktop
{
    internal static class Program
    {
        public const string SiteUrl = "https://garnatah.site";
        public const string SiteHost = "garnatah.site";

        // Sent to the already-running window when the user starts Garnatah a second time.
        public static readonly int WM_SHOWME = NativeMethods.RegisterWindowMessage("Garnatah.ShowMe");

        [STAThread]
        private static void Main()
        {
            using (var mutex = new Mutex(true, @"Local\Garnatah.Desktop.SingleInstance", out bool first))
            {
                if (!first)
                {
                    // Already open: bring that window to the front instead of opening a second one.
                    NativeMethods.PostMessage((IntPtr)NativeMethods.HWND_BROADCAST, WM_SHOWME, IntPtr.Zero, IntPtr.Zero);
                    return;
                }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.Run(new MainForm());
                GC.KeepAlive(mutex);
            }
        }
    }

    internal static class NativeMethods
    {
        public const int HWND_BROADCAST = 0xffff;
        public const int WM_SYSCOMMAND = 0x0112;
        public const int MF_STRING = 0x0000;
        public const int MF_SEPARATOR = 0x0800;

        [DllImport("user32", CharSet = CharSet.Unicode)]
        public static extern int RegisterWindowMessage(string message);

        [DllImport("user32")]
        public static extern bool PostMessage(IntPtr hwnd, int msg, IntPtr wparam, IntPtr lparam);

        [DllImport("user32")]
        public static extern IntPtr GetSystemMenu(IntPtr hWnd, bool bRevert);

        [DllImport("user32", CharSet = CharSet.Unicode)]
        public static extern bool AppendMenu(IntPtr hMenu, int uFlags, int uIDNewItem, string lpNewItem);

        [DllImport("user32")]
        public static extern bool SetForegroundWindow(IntPtr hWnd);
    }
}
