package com.gestion.clientes.Config;

import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.http.HttpMethod;

import org.springframework.security.config.Customizer;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

import org.springframework.security.config.http.SessionCreationPolicy;

import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import org.springframework.security.web.SecurityFilterChain;

import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${security.admin.username}")
    private String adminUsername;

    @Value("${security.admin.password}")
    private String adminPassword;

    @Value("${APP_FRONTEND_ORIGINS:https://canastilla-de-anyi-fashion.carshop.cu}")
    private String frontendOrigins;

    // ============================================
    // CONFIGURACION DE SEGURIDAD
    // ============================================

    @Bean
    public SecurityFilterChain filterChain(

            HttpSecurity http

    ) throws Exception {

        http

                // Mantener compatibilidad con Basic Auth.

                .csrf(csrf -> csrf.disable())

                // Configuracion CORS.

                .cors(cors -> cors.configurationSource(
                        corsConfigurationSource()
                ))

                // No guardar sesiones de autenticacion.

                .sessionManagement(session ->

                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .requestCache(cache -> cache.disable())

                // ========================================
                // PERMISOS DE ACCESO
                // ========================================

                .authorizeHttpRequests(auth -> auth

                        .dispatcherTypeMatchers(
                                DispatcherType.ERROR
                        ).permitAll()

                        // Solicitudes previas del navegador.

                        .requestMatchers(
                                HttpMethod.OPTIONS,
                                "/**"
                        ).permitAll()

                        // =================================
                        // REDIRECCION DE LOS QR ANTIGUOS
                        // =================================

                        // Solo permite abrir el enlace.
                        // No modifica el inventario.
                        // Debe estar antes de /api/admin/**.

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/admin/productos/descontar-stock"
                        ).permitAll()

                        // =================================
                        // EXCLUSIVO DEL ADMINISTRADOR
                        // =================================

                        // Incluye vales, estadisticas,
                        // consultas QR y movimientos
                        // del inventario.

                        .requestMatchers(
                                "/api/admin/**"
                        ).hasRole("ADMIN")

                        // =================================
                        // MONITORIZACION DEL BACKEND
                        // =================================

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/public/ping"
                        ).permitAll()

                        // Permitir monitorizacion de UptimeRobot.

                        .requestMatchers(
                                HttpMethod.HEAD,
                                "/api/public/ping"
                        ).permitAll()

                        // =================================
                        // FOTOGRAFIAS PUBLICAS
                        // =================================

                        .requestMatchers(
                                HttpMethod.GET,
                                "/uploads/**"
                        ).permitAll()

                        // =================================
                        // CATALOGO PUBLICO
                        // =================================

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/productos/**"
                        ).permitAll()

                        // =================================
                        // BUSQUEDA DE DIRECCIONES
                        // =================================

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/public/geocodificar-direccion"
                        ).permitAll()

                        // =================================
                        // VALIDAR ZONA DE MENSAJERIA
                        // =================================

                        // Permitir comprobar si una ubicacion
                        // pertenece a la zona de mensajeria.
                        //
                        // No requiere iniciar sesion.
                        // No modifica inventario ni pedidos.

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/public/validar-zona-mensajeria"
                        ).permitAll()

                        // =================================
                        // CREAR PEDIDOS
                        // =================================

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/pedidos"
                        ).permitAll()

                        // =================================
                        // CONSULTAR VALE MEDIANTE TOKEN
                        // =================================

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/pedidos/*"
                        ).permitAll()

                        // Compatibilidad con carrito anterior.

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/productos/notificar-compra"
                        ).permitAll()

                        // Bloquear cualquier ruta no autorizada.

                        .anyRequest().denyAll()
                )

                .httpBasic(Customizer.withDefaults());

        return http.build();
    }

    // ============================================
    // CONFIGURACION CORS
    // ============================================

    @Bean
    public UrlBasedCorsConfigurationSource
            corsConfigurationSource() {

        CorsConfiguration config =

                new CorsConfiguration();

        List<String> origenesPermitidos =

                Arrays.stream(frontendOrigins.split(","))

                        .map(String::trim)

                        .filter(origen -> !origen.isEmpty())

                        .toList();

        config.setAllowedOrigins(origenesPermitidos);

        config.setAllowedMethods(List.of(

                "GET",

                "POST",

                "PUT",

                "PATCH",

                "DELETE",

                "OPTIONS"
        ));

        config.setAllowedHeaders(List.of(

                "Authorization",

                "Content-Type",

                "Accept",

                "X-Requested-With"
        ));

        config.setAllowCredentials(false);

        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source =

                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration(

                "/**",

                config
        );

        return source;
    }

    // ============================================
    // CODIFICADOR DE CONTRASENAS
    // ============================================

    @Bean
    public PasswordEncoder passwordEncoder() {

        return PasswordEncoderFactories
                .createDelegatingPasswordEncoder();
    }

    // ============================================
    // CONFIGURACION DEL ADMINISTRADOR
    // ============================================

    @Bean
    public UserDetailsService userDetailsService(

            PasswordEncoder passwordEncoder

    ) {

        UserDetails admin = User

                .withUsername(adminUsername)

                .password(
                        passwordEncoder.encode(adminPassword)
                )

                .roles("ADMIN")

                .build();

        return new InMemoryUserDetailsManager(admin);
    }
}