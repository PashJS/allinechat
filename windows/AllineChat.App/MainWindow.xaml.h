#pragma once
#include "MainWindow.g.h"

namespace winrt::AllineChat::implementation {

struct MainWindow : MainWindowT<MainWindow> {
  MainWindow();

  void OnLoginClick(winrt::Windows::Foundation::IInspectable const& sender,
                    winrt::Microsoft::UI::Xaml::RoutedEventArgs const& args);
};

}  // namespace winrt::AllineChat::implementation

namespace winrt::AllineChat::factory_implementation {

struct MainWindow : MainWindowT<MainWindow, implementation::MainWindow> {};

}  // namespace winrt::AllineChat::factory_implementation
