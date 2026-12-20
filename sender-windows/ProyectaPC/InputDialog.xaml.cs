using System.Windows;
using System.Windows.Input;

namespace ProyectaPC;

/// <summary>Small dark dialog that asks for one value (a PIN or an IP address).</summary>
public partial class InputDialog : Window
{
    private readonly Func<string, string?> _validate;

    public string Value => TxtInput.Text.Trim();

    private InputDialog(Window owner, string title, string message, Func<string, string?> validate, int maxLength)
    {
        InitializeComponent();
        Owner = owner;
        TxtTitle.Text = title;
        TxtMessage.Text = message;
        TxtInput.MaxLength = maxLength;
        _validate = validate;
        Loaded += (_, _) => TxtInput.Focus();
    }

    /// <summary>Returns the entered value, or null if the user cancelled.</summary>
    public static string? Ask(Window owner, string title, string message, Func<string, string?> validate, int maxLength = 64)
    {
        var dialog = new InputDialog(owner, title, message, validate, maxLength);
        return dialog.ShowDialog() == true ? dialog.Value : null;
    }

    private void Ok_Click(object sender, RoutedEventArgs e)
    {
        var error = _validate(Value);
        if (error != null)
        {
            TxtError.Text = error;
            TxtError.Visibility = Visibility.Visible;
            return;
        }
        DialogResult = true;
    }

    private void Cancel_Click(object sender, RoutedEventArgs e) => DialogResult = false;

    private void Input_KeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Enter)
        {
            Ok_Click(sender, e);
        }
        else if (e.Key == Key.Escape)
        {
            DialogResult = false;
        }
    }
}
