using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.IO;
using System.Text;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

// One session per import. Only the selected-course table crosses the process boundary.
internal sealed partial class TongjiBrowser : Form
{
    const string Portal = "https://1.tongji.edu.cn";
    const string Login = Portal + "/api/ssoservice/system/loginIn";
    const string Target = Portal + "/GraduateStudentTimeTable";
    const string Identity = "iam.tongji.edu.cn";
    const string LoginHint = "登录成功后，请点击右侧「前往课表」按钮。";
    readonly LinkLabel target;
    readonly WebView2 web = new WebView2 { Dock = DockStyle.Fill };
    readonly Label status = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft,
        AutoEllipsis = true, ForeColor = Color.FromArgb(72,83,103) };
    readonly Button read = new Button { Text = "确认提取", Width = 116, Dock = DockStyle.Right,
        Enabled = false, FlatStyle = FlatStyle.Flat, ForeColor = Color.White, Cursor = Cursors.Hand };
    readonly ProgressBar progress = new ProgressBar { Dock = DockStyle.Bottom, Height = 3,
        Style = ProgressBarStyle.Marquee, MarqueeAnimationSpeed = 24 };
    readonly Timer poll = new Timer { Interval = 650 };
    readonly string script;
    readonly string profile;
    readonly Panel bar = new Panel { Dock = DockStyle.Bottom, Height = 74, Padding = new Padding(20,17,20,17) };
    bool reading, checking, loading, closing, cleaned, initialized;
    bool interrupted, recovered;
    int upgrades;
    string blockedDestination;
    ulong currentId;
    int revision;
    DateTime started;

    TongjiBrowser(string script, Color primary, string profile)
    {
        this.profile = profile;
        this.script = script;
        SuspendLayout();
        Text = "同济大学  ·  导入课表   |   KaiXu";
        StartPosition = FormStartPosition.CenterScreen;
        Font = new Font("Microsoft YaHei UI", 10);
        AutoScaleDimensions = new SizeF(96, 96);
        AutoScaleMode = AutoScaleMode.Dpi;
        Size = new Size(1120, 800);
        MinimumSize = new Size(740, 480);
        BackColor = Color.White;
        read.FlatAppearance.BorderSize = 0;
        read.BackColor = primary;
        read.Resize += delegate {
            using (var path = new GraphicsPath()) {
                int h = read.Height;
                if (h <= 0 || read.Width < h) return;
                path.AddArc(0,0,h,h,90,180);
                path.AddArc(read.Width-h,0,h,h,270,180);
                var old = read.Region;
                read.Region = new Region(path);
                if (old != null) old.Dispose();
            }
        };
        read.Click += Extract;
        var refresh = Link("刷新", 66, primary);
        target = Link("前往课表", 94, primary);
        refresh.Click += delegate {
            if (!initialized || closing) return;
            recovered = false;
            upgrades = 0;
            blockedDestination = null;
            if (interrupted) web.CoreWebView2.Navigate(Login);
            else web.Reload();
        };
        target.LinkClicked += delegate {
            if (!initialized || closing) return;
            Loading("正在进入研究生课表…");
            web.CoreWebView2.Navigate(Target);
        };
        bar.Controls.AddRange(new Control[] { status, refresh, target, read });
        Controls.AddRange(new Control[] { web, progress, bar });
        ResumeLayout(true);
        poll.Tick += CheckPage;
        FormClosed += delegate { poll.Dispose(); };
        FormClosing += EndSession;
        Shown += Start;
    }

    static LinkLabel Link(string label, int width, Color primary) {
        return new LinkLabel { Text = label, Dock = DockStyle.Right, Width = width,
            TextAlign = ContentAlignment.MiddleCenter, LinkColor = primary, LinkBehavior = LinkBehavior.HoverUnderline };
    }

    static bool SchoolHost(Uri url) {
        return url.UserInfo == "" && (url.IdnHost == "tongji.edu.cn" ||
            url.IdnHost.EndsWith(".tongji.edu.cn", StringComparison.OrdinalIgnoreCase));
    }

    // Some SSO hops use a separate HTTPS port. This permission is for browsing only.
    static bool School(string address) {
        Uri url;
        return Uri.TryCreate(address, UriKind.Absolute, out url) && url.Scheme == "https" && SchoolHost(url);
    }

    static string SecureHop(string address) {
        Uri url;
        if (!Uri.TryCreate(address, UriKind.Absolute, out url) || url.Scheme != "http" ||
            !url.IsDefaultPort || !SchoolHost(url)) return null;
        return new UriBuilder(url) { Scheme = "https", Port = -1 }.Uri.AbsoluteUri;
    }

    // Never display paths, query parameters, fragments or user information from an auth URL.
    static string Destination(string address) {
        Uri url;
        if (!Uri.TryCreate(address, UriKind.Absolute, out url)) return "未知地址";
        if (url.Scheme != "https" && url.Scheme != "http") return "非网页链接";
        return url.Scheme + "://" + url.IdnHost + (url.IsDefaultPort ? "" : ":" + url.Port);
    }

    void StopLoading(string message) {
        revision++;
        loading = false;
        read.Enabled = false;
        progress.Visible = false;
        poll.Stop();
        status.Text = message;
    }

    void Blocked(string address) {
        interrupted = true;
        blockedDestination = Destination(address);
        StopLoading("未访问 " + blockedDestination + "，可刷新重登或前往课表。");
    }

    void NavigateAfterCancel(string destination) {
        int version = revision;
        // Leave the WebView2 callback before navigating, and never supersede a newer navigation.
        BeginInvoke(new Action(delegate {
            if (!closing && !IsDisposed && interrupted && version == revision)
                web.CoreWebView2.Navigate(destination);
        }));
    }

    void OnNavigation(object sender, CoreWebView2NavigationStartingEventArgs e) {
        if (closing) { e.Cancel = true; return; }
        if (!School(e.Uri) && e.Uri != "about:blank") {
            e.Cancel = true;
            Blocked(e.Uri);
            string secure = SecureHop(e.Uri);
            if (secure != null && upgrades < 2) {
                upgrades++;
                NavigateAfterCancel(secure);
            } else if (!recovered && web.Source != null && School(web.Source.AbsoluteUri) &&
                (web.Source.Host == Identity || web.Source.Host == "1.tongji.edu.cn")) {
                // Re-enter through the school's own login endpoint with this session's cookies.
                // Never forward a blocked destination or its parameters to another origin.
                recovered = true;
                NavigateAfterCancel(Login);
            }
            return;
        }
        interrupted = false;
        loading = true;
        currentId = e.NavigationId;
        Loading(Destination(e.Uri) + "  ·  正在连接…");
    }

    bool AtTable() {
        return web.Source != null && School(web.Source.AbsoluteUri) &&
            web.Source.GetLeftPart(UriPartial.Path).TrimEnd('/') == Target;
    }

    void Loading(string message) {
        revision++;
        started = DateTime.UtcNow;
        read.Enabled = false;
        status.Text = message;
        progress.Visible = true;
        poll.Start();
    }

    void PageChanged() {
        if (closing || interrupted || web.Source == null) return;
        if (web.Source.AbsoluteUri == "about:blank") {
            StopLoading("等待认证页面跳转，可点击「前往课表」。");
            return;
        }
        if (!AtTable() && !loading) {
            StopLoading(LoginHint);
            return;
        }
        Loading(AtTable() ? "正在等待已选课程列表…" : "正在打开教务系统…");
    }

    async void CheckPage(object sender, EventArgs args) {
        if (checking || closing || reading || !initialized) return;
        if ((DateTime.UtcNow - started).TotalSeconds > 25 && progress.Visible) {
            progress.Visible = false;
            status.Text = loading ? "加载较慢，可稍候或刷新页面。" : "尚未找到已选课程，请核对学期或刷新。";
        }
        if (loading || interrupted || !AtTable()) return;
        int version = revision;
        checking = true;
        try {
            var result = await web.CoreWebView2.ExecuteScriptAsync(script + "(true)");
            if (closing || IsDisposed || version != revision || reading) return;
            bool ready = result == "true";
            if (read.Enabled != ready) {
                read.Enabled = ready;
                progress.Visible = !ready;
                started = DateTime.UtcNow;
                status.Text = ready ? "已找到课程列表，请核对学期后确认提取。" : "正在等待已选课程列表…";
            }
        } catch (Exception) {
            // A navigation can dispose the document while the check is in flight.
            if (!IsDisposed && version == revision) read.Enabled = false;
        } finally { checking = false; }
    }

    static void Configure(CoreWebView2 core) {
        core.Settings.IsPasswordAutosaveEnabled = false;
        core.Settings.IsGeneralAutofillEnabled = false;
        core.Settings.IsWebMessageEnabled = false;
        core.Settings.AreHostObjectsAllowed = false;
        core.DownloadStarting += (s,e) => e.Cancel = true;
    }

    // Preserve window.opener, postMessage and the shared WebView environment for SSO popups.
    async void OpenPopup(object sender, CoreWebView2NewWindowRequestedEventArgs e) {
        e.Handled = true;
        if (closing) return;
        if (!School(e.Uri) && e.Uri != "about:blank" && !String.IsNullOrEmpty(e.Uri)) {
            string secure = SecureHop(e.Uri);
            if (secure != null && upgrades < 2) {
                upgrades++;
                BeginInvoke(new Action(delegate { if (!closing) web.CoreWebView2.Navigate(secure); }));
            } else status.Text = "未打开 " + Destination(e.Uri) + "，请确认认证方式。";
            return;
        }
        using (var deferral = e.GetDeferral()) {
            var child = new Form { Width = Width * 3 / 4, Height = Height * 4 / 5,
                StartPosition = FormStartPosition.CenterParent, Text = "同济大学  ·  统一认证" };
            var view = new WebView2 { Dock = DockStyle.Fill };
            child.Controls.Add(view);
            try {
                await view.EnsureCoreWebView2Async(web.CoreWebView2.Environment);
                if (closing || IsDisposed) { child.Dispose(); return; }
                var core = view.CoreWebView2;
                Configure(core);
                int popupUpgrades = 0;
                core.NavigationStarting += (s,nav) => {
                    if (nav.Uri == "about:blank" || School(nav.Uri)) return;
                    nav.Cancel = true;
                    string secure = SecureHop(nav.Uri);
                    if (secure != null && popupUpgrades++ < 2) {
                        BeginInvoke(new Action(delegate { if (!child.IsDisposed) core.Navigate(secure); }));
                    } else {
                        child.Text = "未访问 " + Destination(nav.Uri) + "  ·  请关闭窗口后重试";
                    }
                };
                core.NewWindowRequested += OpenPopup;
                core.WindowCloseRequested += delegate { child.Close(); };
                e.NewWindow = core;
                child.Show(this);
            } catch (Exception) {
                child.Dispose();
                if (!closing) status.Text = "无法打开认证窗口，请刷新后重试。";
            }
        }
    }

    // Keep the HTTP cache across launches, but never reuse identity or site storage.
    static System.Threading.Tasks.Task ClearSession(CoreWebView2 core) {
        return core.Profile.ClearBrowsingDataAsync(CoreWebView2BrowsingDataKinds.AllSite |
            CoreWebView2BrowsingDataKinds.ServiceWorkers | CoreWebView2BrowsingDataKinds.BrowsingHistory |
            CoreWebView2BrowsingDataKinds.GeneralAutofill | CoreWebView2BrowsingDataKinds.PasswordAutosave);
    }

    // The desktop host closes stdin on cancellation (or if KaiXu exits).
    async void WatchParent(object sender, EventArgs args) {
        try {
            await System.Threading.Tasks.Task.Run(() => Console.OpenStandardInput().ReadByte());
        } catch (IOException) { }
        if (!closing && !IsDisposed) Close();
    }

    async void EndSession(object sender, FormClosingEventArgs e) {
        if (!initialized || cleaned) return;
        e.Cancel = true;
        if (closing) return;
        closing = true;
        poll.Stop();
        Hide();
        foreach (Form child in OwnedForms) child.Close();
        try {
            web.CoreWebView2.Stop();
            await ClearSession(web.CoreWebView2);
        } catch (Exception) {
            // Startup always clears again, including after a crash or forced cancellation.
            Environment.ExitCode = 4;
        }
        cleaned = true;
        BeginInvoke(new Action(Close));
    }

    async void Start(object sender, EventArgs args) {
        try {
            var area = Screen.FromControl(this).WorkingArea;
            Size = new Size(Math.Min(Width, area.Width), Math.Min(Height, area.Height));
            CenterToScreen();
            status.Text = "正在连接同济大学…";
            web.CreationProperties = new CoreWebView2CreationProperties { UserDataFolder = profile };
            await web.EnsureCoreWebView2Async();
            if (IsDisposed) return;
            var core = web.CoreWebView2;
            Configure(core);
            try { await ClearSession(core); }
            catch (Exception) { Environment.ExitCode = 4; Close(); return; }
            if (IsDisposed) return;
            initialized = true;
            core.NewWindowRequested += OpenPopup;
            core.NavigationStarting += OnNavigation;
            core.SourceChanged += (s,e) => PageChanged();
            core.DOMContentLoaded += (s,e) => {
                if (closing || interrupted || e.NavigationId != currentId || !AtTable()) return;
                loading = false;
                PageChanged();
            };
            core.NavigationCompleted += (s,e) => {
                if (closing || interrupted || currentId != e.NavigationId) return;
                loading = false;
                if (!e.IsSuccess || e.HttpStatusCode >= 400) {
                    if (e.WebErrorStatus == CoreWebView2WebErrorStatus.OperationCanceled ||
                        e.WebErrorStatus == CoreWebView2WebErrorStatus.ConnectionAborted) {
                        StopLoading("导航已中断，可刷新或前往课表。");
                        return;
                    }
                    StopLoading("页面加载失败，请检查网络或刷新。");
                    return;
                }
                PageChanged();
            };
            // Use the portal's own SSO entry, not a captured IAM URL or a saved ticket.
            core.Navigate(Login);
        } catch (Exception) {
            if (!IsDisposed) { Environment.ExitCode = 2; Close(); }
        }
    }

    async void Extract(object sender, EventArgs args) {
        if (reading || !read.Enabled || !AtTable()) return;
        int version = revision;
        reading = true;
        read.Enabled = false;
        status.Text = "正在读取已选课程…";
        try {
            string json = await web.CoreWebView2.ExecuteScriptAsync(script + "(false)");
            if (closing || IsDisposed || version != revision || !AtTable()) return;
            if (String.IsNullOrEmpty(json) || json == "null" || json == "[]") {
                status.Text = "未找到已选课程，请确认学期并等待列表加载后重试。";
                return;
            }
            if (json.Length > 262144) {
                status.Text = "课表内容过多，请选择单个学期。";
                return;
            }
            byte[] bytes = Encoding.UTF8.GetBytes(json);
            using (var output = Console.OpenStandardOutput()) output.Write(bytes,0,bytes.Length);
            Close();
        } catch (Exception) {
            if (!IsDisposed) status.Text = "读取失败，请重新进入课表后再试。";
        } finally { reading = false; }
    }

    [STAThread]
    static void Main(string[] args) {
        bool first;
        using (var guard = new System.Threading.Mutex(true, @"Local\KaiXu.TongjiBrowser", out first)) {
            if (!first) { Environment.ExitCode = 3; return; }
            Application.EnableVisualStyles();
            string script = File.ReadAllText("tongji-extract.js", Encoding.UTF8);
            var profile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "KaiXu", "TongjiWebView");
            var window = new TongjiBrowser(script, ColorTranslator.FromHtml(args[0]), profile);
            window.Shown += window.WatchParent;
            Application.Run(window);
        }
    }
}
