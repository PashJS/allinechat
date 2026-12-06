#include "pch.h"
#include "MainWindow.xaml.h"
#if __has_include("MainWindow.g.cpp")
#include "MainWindow.g.cpp"
#endif

#include <thread>
#include <string>
#include "alline/api.h"

using namespace winrt;
using namespace winrt::Microsoft::UI::Xaml;

namespace winrt::AllineChat::implementation {

MainWindow::MainWindow() {
  InitializeComponent();
  Title(L"Alline Chat");
}

void MainWindow::OnLoginClick(IInspectable const&, RoutedEventArgs const&) {
  std::string email = winrt::to_string(EmailBox().Text());
  std::string password = winrt::to_string(PasswordBox().Password());
  if (email.empty() || password.empty()) {
    StatusText().Text(L"Enter your email/username and password.");
    return;
  }

  LoginButton().IsEnabled(false);
  StatusText().Text(L"Signing in…");

  auto dispatcher = DispatcherQueue();
  auto weak = get_weak();

  // Networking off the UI thread; hop back via the DispatcherQueue to update UI.
  std::thread([email, password, dispatcher, weak]() {
    alline::Api api("https://allinechat.com");
    alline::AuthResult r = api.login(email, password);
    dispatcher.TryEnqueue([weak, r]() {
      auto self = weak.get();
      if (!self) return;
      self->LoginButton().IsEnabled(true);
      if (r.success) {
        self->StatusText().Text(winrt::to_hstring("Signed in as " + r.user.username + " 🎉"));
      } else {
        self->StatusText().Text(winrt::to_hstring(r.error.empty() ? "Sign-in failed." : r.error));
      }
    });
  }).detach();
}

}  // namespace winrt::AllineChat::implementation
