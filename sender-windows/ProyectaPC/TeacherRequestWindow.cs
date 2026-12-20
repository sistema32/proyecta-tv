using System.Windows;
using ProyectaPC.Services;

namespace ProyectaPC;

/// <summary>Teacher mode: a student's computer asks to show its screen on the TV.</summary>
public sealed class TeacherRequestWindow : DarkDialog
{
    public string RequestId { get; }

    public TeacherRequestWindow(Window owner, TvEntry tv, TeacherRequest request, Func<bool, Task> answer)
        : base(owner, "Solicitud para mostrar", 440)
    {
        RequestId = request.Id;
        Topmost = true;
        Body.Children.Add(Paragraph($"{request.Sender} quiere mostrar su pantalla en {tv.Name}.", 4));
        Body.Children.Add(Paragraph("Si aceptas, reemplaza lo que se ve ahora. Puedes volver a tu pantalla con Transmitir.", 8));
        AddButton("Rechazar", async (_, _) =>
        {
            await answer(false);
            Close();
        });
        AddButton("Aceptar", async (_, _) =>
        {
            await answer(true);
            Close();
        }, primary: true);
    }
}
