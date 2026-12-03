using System;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Gen5WStudio.Models;
using Gen5WStudio.Services;

namespace Gen5WStudio;

public sealed class StoreAuthDialog : Window
{
    private readonly string baseUrl;
    private readonly TabControl tabs;
    private readonly TextBox loginUserBox = new();
    private readonly TextBox loginPassBox = new() { PasswordChar = '\u2022' };
    private readonly TextBox regUserBox = new();
    private readonly TextBox regPassBox = new() { PasswordChar = '\u2022' };
    private readonly TextBox regConfirmBox = new() { PasswordChar = '\u2022' };
    private readonly Border errorBorder;
    private readonly TextBlock errorText = new() { TextWrapping = TextWrapping.Wrap, Foreground = new SolidColorBrush(Color.Parse("#FFFCA5A5")) };
    private readonly TextBlock busyText = new() { Foreground = UiHelpers.TextMuted, FontSize = 11.5 };
    private readonly Button signInBtn;
    private readonly Button registerBtn;

    public StoredStoreSession? AuthenticatedSession { get; private set; }
    public bool Accepted { get; private set; }

    public StoreAuthDialog(string baseUrl, bool startOnRegisterTab = false, string? bannerMessage = null)
    {
        this.baseUrl = string.IsNullOrWhiteSpace(baseUrl) ? ThemeStoreClient.DefaultBaseUrl : baseUrl.Trim();
        Title = "Theme Store Account";
        Width = 450;
        SizeToContent = SizeToContent.Height;
        CanResize = false;
        WindowStartupLocation = WindowStartupLocation.CenterOwner;

        errorBorder = new Border
        {
            IsVisible = false,
            Background = new SolidColorBrush(Color.Parse("#FF3B1219")),
            BorderBrush = new SolidColorBrush(Color.Parse("#FFEF4444")),
            BorderThickness = new Thickness(1),
            CornerRadius = new CornerRadius(6),
            Padding = new Thickness(10, 7),
            Child = errorText
        };

        signInBtn = UiHelpers.StyledButton("Sign In", "#FF1E3A8A", "#FF3B82F6");
        registerBtn = UiHelpers.StyledButton("Create Account", "#FF065F46", "#FF10B981");

        signInBtn.Click += async (_, _) => await DoSignInAsync();
        registerBtn.Click += async (_, _) => await DoRegisterAsync();

        var loginPanel = new StackPanel
        {
            Spacing = 6,
            Margin = new Thickness(0, 8, 0, 0),
            Children =
            {
                UiHelpers.FieldLabel("Username"), loginUserBox,
                UiHelpers.FieldLabel("Password"), loginPassBox,
                signInBtn
            }
        };

        var regPanel = new StackPanel
        {
            Spacing = 6,
            Margin = new Thickness(0, 8, 0, 0),
            Children =
            {
                UiHelpers.FieldLabel("Choose Username"), regUserBox,
                UiHelpers.FieldLabel("Password (8+ chars)"), regPassBox,
                UiHelpers.FieldLabel("Confirm Password"), regConfirmBox,
                registerBtn
            }
        };

        tabs = new TabControl
        {
            Items =
            {
                new TabItem { Header = "Sign In", Content = loginPanel },
                new TabItem { Header = "Register", Content = regPanel }
            },
            SelectedIndex = startOnRegisterTab ? 1 : 0
        };

        string originLabel;
        try { originLabel = "Server: " + StoreAuthStorage.NormalizeOrigin(this.baseUrl); }
        catch { originLabel = "Server: " + this.baseUrl; }

        var root = new StackPanel { Spacing = 8 };
        root.Children.Add(new TextBlock { Text = originLabel, Foreground = UiHelpers.TextMuted, FontSize = 11.5 });
        if (!string.IsNullOrWhiteSpace(bannerMessage))
        {
            root.Children.Add(new Border
            {
                Background = new SolidColorBrush(Color.Parse("#FF172554")),
                BorderBrush = new SolidColorBrush(Color.Parse("#FF3B82F6")),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(6),
                Padding = new Thickness(10, 7),
                Child = new TextBlock { Text = bannerMessage.Trim(), TextWrapping = TextWrapping.Wrap, Foreground = UiHelpers.TextPrimary }
            });
        }
        root.Children.Add(errorBorder);
        root.Children.Add(tabs);
        root.Children.Add(busyText);

        var cancelBtn = UiHelpers.StyledButton("Cancel");
        cancelBtn.HorizontalAlignment = HorizontalAlignment.Right;
        cancelBtn.Click += (_, _) => { Accepted = false; Close(); };
        root.Children.Add(cancelBtn);

        Content = new Border { Padding = new Thickness(18), Child = root };
    }

    private void ShowError(string msg) { errorText.Text = msg; errorBorder.IsVisible = true; }
    private void ClearError() { errorText.Text = ""; errorBorder.IsVisible = false; }

    private void SetBusy(bool busy, string status = "")
    {
        signInBtn.IsEnabled = !busy;
        registerBtn.IsEnabled = !busy;
        tabs.IsEnabled = !busy;
        busyText.Text = status;
    }

    private void CompleteSuccess(StoreAuthResponse resp, string fallbackUsername)
    {
        var session = new StoredStoreSession
        {
            Username = !string.IsNullOrWhiteSpace(resp.Account?.Username) ? resp.Account!.Username : fallbackUsername,
            CreatedAt = resp.Account?.CreatedAt,
            Token = resp.Token!,
            ExpiresAt = resp.ExpiresAt
        };
        StoreAuthStorage.SaveSession(baseUrl, session);
        AuthenticatedSession = session;
        Accepted = true;
        Close();
    }

    private async System.Threading.Tasks.Task DoSignInAsync()
    {
        ClearError();
        string user = (loginUserBox.Text ?? "").Trim();
        string pass = loginPassBox.Text ?? "";
        if (string.IsNullOrWhiteSpace(user) || string.IsNullOrEmpty(pass)) { ShowError("Enter username and password."); return; }
        SetBusy(true, "Signing in...");
        try
        {
            var resp = await ThemeStoreClient.LoginAsync(baseUrl, user, pass);
            CompleteSuccess(resp, user);
        }
        catch (ThemeStoreApiException apiEx) { ShowError(apiEx.FormatFriendlyMessage()); }
        catch (Exception ex) { ShowError("Could not reach Theme Store: " + ex.Message); }
        finally { SetBusy(false); }
    }

    private async System.Threading.Tasks.Task DoRegisterAsync()
    {
        ClearError();
        string user = (regUserBox.Text ?? "").Trim();
        string pass = regPassBox.Text ?? "";
        string conf = regConfirmBox.Text ?? "";
        if (!ThemeStoreClient.ValidateUsername(user, out string uErr)) { ShowError(uErr); return; }
        if (!ThemeStoreClient.ValidatePassword(pass, out string pErr)) { ShowError(pErr); return; }
        if (pass != conf) { ShowError("Passwords do not match."); return; }
        SetBusy(true, "Creating account...");
        try
        {
            var resp = await ThemeStoreClient.RegisterAsync(baseUrl, user, pass);
            CompleteSuccess(resp, user);
        }
        catch (ThemeStoreApiException apiEx) { ShowError(apiEx.FormatFriendlyMessage()); }
        catch (Exception ex) { ShowError("Could not reach Theme Store: " + ex.Message); }
        finally { SetBusy(false); }
    }
}
