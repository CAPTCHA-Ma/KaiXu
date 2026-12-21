using System;
using System.Drawing;
using System.IO;
using System.Text;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;

internal static class BrowserTest {
    [STAThread]
    static int Main() { return TongjiBrowser.TestSlowLogin(); }
}

internal sealed partial class TongjiBrowser {
    internal static int TestSlowLogin() {
        Application.EnableVisualStyles();
        if (!School("https://iam.tongji.edu.cn:8443/login") ||
            School("https://iam.tongji.edu.cn.example.org/") ||
            School("https://example.org@iam.tongji.edu.cn/") ||
            SecureHop("http://1.tongji.edu.cn/home?a=1#ok") != Portal + "/home?a=1#ok" ||
            SecureHop("http://example.org/") != null ||
            Destination("https://example.org/path?ticket=abc#private") != "https://example.org")
            return 14;
        var window = new TongjiBrowser(File.ReadAllText("tongji-extract.js"), Color.Blue,
            Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "test-profile"));
        window.ShowInTaskbar = false;
        window.Opacity = 0;
        var timeout = new Timer { Interval = 15000 };
        timeout.Tick += delegate {
            Console.Error.WriteLine("Timeout: " + window.status.Text);
            Environment.Exit(10);
        };
        timeout.Start();
        bool sawLogin = false, clicked = false, manual = false;
        int visits = 0, tableVisits = 0;
        window.web.CoreWebView2InitializationCompleted += (s,a) => {
            if (!a.IsSuccess) Environment.Exit(11);
            var core = window.web.CoreWebView2;
            core.SourceChanged += async (sender,e) => {
                if (core.Source != Portal + "/#/home") return;
                // Leave the authenticated home page open for two former polling intervals.
                await System.Threading.Tasks.Task.Delay(1500);
                if (tableVisits != 0 || window.status.Text != LoginHint || window.poll.Enabled ||
                    window.progress.Visible || window.read.Enabled) Environment.Exit(22);
                manual = true;
                ((IButtonControl)window.target).PerformClick();
            };
            core.SourceChanged += (sender,e) => {
                if (window.web.Source.Host == "untrusted.invalid" || window.web.Source.Scheme == "http") Environment.Exit(18);
            };
            core.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += (sender,e) => {
                string html = "";
                switch (e.Request.Uri) {
                    case Login:
                        visits++;
                        if (visits == 1) core.NavigationStarting += (src,nav) => {
                            if (new Uri(nav.Uri).Host == "untrusted.invalid") {
                                if (!nav.Cancel || !window.interrupted || window.loading ||
                                    window.poll.Enabled || window.progress.Visible) Environment.Exit(16);
                                if (window.status.Text.Contains("ticket") || window.status.Text.Contains("private"))
                                    Environment.Exit(20);
                            }
                            if (nav.Uri.StartsWith("http:") && !nav.Cancel) Environment.Exit(17);
                        };
                        if (visits > 2) Environment.Exit(15);
                        if (visits == 2 && (!window.recovered || window.blockedDestination != "https://untrusted.invalid"))
                            Environment.Exit(19);
                        html = visits == 1
                            ? "<script>location.replace('https://iam.tongji.edu.cn/login')</script>"
                            : "<script>location.replace('https://iam.tongji.edu.cn:8443/return')</script>";
                        break;
                    case "https://iam.tongji.edu.cn/login":
                        sawLogin = true;
                        html = "<script>location.replace('https://untrusted.invalid/other?ticket=private')</script>";
                        break;
                    case "https://untrusted.invalid/other?ticket=private":
                        html = "Blocked";
                        break;
                    case "https://iam.tongji.edu.cn:8443/return":
                        html = "<script>location.replace('http://1.tongji.edu.cn/home')</script>";
                        break;
                    case "http://1.tongji.edu.cn/home":
                        html = "Blocked";
                        break;
                    case Portal + "/home":
                        html = @"<body><div id='app'>正在登录…</div><script>
                            setTimeout(() => {
                                sessionStorage.setItem('ready', 'yes');
                                history.replaceState({}, '', '/#/home');
                                document.getElementById('app').innerHTML='<div>首页</div><div>教学服务</div>';
                            }, 1600);
                        </script>";
                        break;
                    case Target:
                        if (!manual || ++tableVisits != 1) Environment.Exit(21);
                        // Navigating before the callback finishes will leave this page empty.
                        html = @"<body><div id='app'></div><script>
                            if (sessionStorage.getItem('ready') === 'yes') setTimeout(() => {
                                document.getElementById('app').innerHTML =
                                '<div class=el-table><div class=el-table__header-wrapper><table><thead><tr>' +
                                '<th>课程名称</th><th>上课时间</th><th>教学地点</th></tr></thead></table></div>' +
                                '<div class=el-table__body-wrapper><table><tbody><tr><td>操作系统</td>' +
                                '<td>星期三 3-4节 [1-16]<br>星期五 1-2节 [1-8]</td>' +
                                '<td><div class=cell>博楼 B111<br>济事楼 201</div></td></tr></tbody></table></div></div>';
                            }, 1200);
                        </script>";
                        break;
                }
                e.Response = core.Environment.CreateWebResourceResponse(
                    new MemoryStream(Encoding.UTF8.GetBytes(html)), 200, "OK", "Content-Type: text/html; charset=utf-8");
            };
            window.read.EnabledChanged += delegate {
                if (!window.read.Enabled) return;
                if (!sawLogin || visits != 2 || tableVisits != 1 || !manual ||
                    !window.AtTable() || window.interrupted) Environment.Exit(12);
                clicked = true;
                window.BeginInvoke(new Action(window.read.PerformClick));
            };
        };
        Application.Run(window);
        return clicked ? Environment.ExitCode : 13;
    }
}
