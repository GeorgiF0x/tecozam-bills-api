package com.tecozam.bills.shared.infrastructure.security;

import com.tecozam.bills.auth.domain.Usuario;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioOficinaRepository;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService {

    private final UsuarioRepository usuarioRepository;
    private final UsuarioOficinaRepository usuarioOficinaRepository;
    private final UsuarioCampoRepository usuarioCampoRepository;

    /**
     * Carga el usuario de la tabla que indica el claim {@code tipo} del JWT. Sin
     * esto, un operario con el mismo username que un usuario de oficina entraba
     * con su clave de campo y recibia el rol de oficina (p. ej. ADMIN).
     */
    public UserDetails loadUserByUsernameAndTipo(String username, String tipo) {
        Optional<UserDetails> usuario = switch (tipo == null ? "" : tipo) {
            case "OFICINA" -> oficina(username);
            case "CAMPO" -> campo(username);
            default -> Optional.of(loadUserByUsername(username));
        };
        return usuario.orElseThrow(() -> new UsernameNotFoundException(
                "Usuario no encontrado o inactivo: " + username));
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        // Buscar primero en usuarios_oficina
        Optional<UserDetails> oficinaOpt = oficina(username);
        if (oficinaOpt.isPresent()) {
            return oficinaOpt.get();
        }

        // Buscar en usuarios_campo
        Optional<UserDetails> campoOpt = campo(username);
        if (campoOpt.isPresent()) {
            return campoOpt.get();
        }

        // Fallback: tabla legacy usuarios
        Usuario usuario = usuarioRepository.findByUsernameAndActivoTrue(username)
                .orElseThrow(() -> new UsernameNotFoundException(
                        "Usuario no encontrado o inactivo: " + username));

        String authority = "ROLE_" + usuario.getRol().name();
        return new User(usuario.getUsername(), usuario.getPassword(),
                List.of(new SimpleGrantedAuthority(authority)));
    }

    // Un usuario eliminado (borrado logico) conserva activo=true: hay que mirar eliminadoEn.
    private Optional<UserDetails> oficina(String username) {
        return usuarioOficinaRepository.findByUsernameAndActivoTrue(username)
                .filter(u -> !u.isEliminado())
                .map(u -> new User(u.getUsername(), u.getPassword(),
                        List.of(new SimpleGrantedAuthority("ROLE_" + u.getRol().name()))));
    }

    private Optional<UserDetails> campo(String username) {
        return usuarioCampoRepository.findByUsernameAndActivoTrue(username)
                .filter(u -> !u.isEliminado())
                .map(u -> new User(u.getUsername(), u.getPassword(), u.isPuedeEditarTickets()
                        ? List.of(new SimpleGrantedAuthority("ROLE_CAMPO"), new SimpleGrantedAuthority("PERM_EDITAR_TICKETS"))
                        : List.of(new SimpleGrantedAuthority("ROLE_CAMPO"))));
    }
}
