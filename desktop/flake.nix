{
  description = "Project Nox Desktop (Linux x86_64) — NixOS FHS environment for AppImage & native builds";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs = { self, nixpkgs }:
    let
      system = "x86_64-linux";
      pkgs = nixpkgs.legacyPackages.${system};
    in {
      apps.${system}.default = {
        type = "app";
        program = toString (pkgs.writeShellScript "project-nox-run" ''
          export PATH="${pkgs.bubblewrap}/bin:$PATH"
          exec ${pkgs.appimage-run}/bin/appimage-run "''${PROJECT_NOX_APPIMAGE:-./Project-Nox-0.4.1-Preview-x86_64.AppImage}" "$@"
        '');
      };

      devShells.${system}.default = pkgs.mkShell {
        packages = with pkgs; [
          bubblewrap
          appimage-run
          webkitgtk_4_1
          gtk3
          mpv
          onnxruntime
          openjdk21_headless
          libayatana-appindicator
          librsvg
          openssl
        ];
        shellHook = ''
          export PATH="${pkgs.bubblewrap}/bin:$PATH"
          echo "Project Nox NixOS environment ready (bwrap: $(command -v bwrap))."
        '';
      };
    };
}
