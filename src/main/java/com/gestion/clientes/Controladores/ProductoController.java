package com.gestion.clientes.Controladores;

import com.gestion.clientes.Entidades.MovimientoInventarioQr;
import com.gestion.clientes.Entidades.Producto;
import com.gestion.clientes.Entidades.ProductoFoto;
import com.gestion.clientes.Entidades.ProductoTalla;

import com.gestion.clientes.Repositorios.ProductoRepository;

import com.gestion.clientes.Servicios.CloudinaryService;
import com.gestion.clientes.Servicios.MovimientoInventarioQrService;
import com.gestion.clientes.Servicios.TasaCambioService;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.transaction.annotation.Transactional;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@RestController
@RequestMapping("/api")
public class ProductoController {

    private final ProductoRepository productoRepository;
    private final CloudinaryService cloudinaryService;
    private final TasaCambioService tasaCambioService;
    private final MovimientoInventarioQrService movimientoQrService;

    public ProductoController(
            ProductoRepository productoRepository,
            CloudinaryService cloudinaryService,
            TasaCambioService tasaCambioService,
            MovimientoInventarioQrService movimientoQrService
    ) {
        this.productoRepository = productoRepository;
        this.cloudinaryService = cloudinaryService;
        this.tasaCambioService = tasaCambioService;
        this.movimientoQrService = movimientoQrService;
    }

    // ============================================
    // 1. CATALOGO PUBLICO
    // SOLO PRODUCTOS CON EXISTENCIAS
    // ============================================

    @GetMapping("/productos")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> listarProductosPaginados(
            @RequestParam(name = "page", defaultValue = "0") int page
    ) {
        return listarProductosPorStock(page, "DISPONIBLES");
    }

    // ============================================
    // LISTAR PRODUCTOS PARA EL ADMINISTRADOR
    // ============================================

    @GetMapping("/admin/productos")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> listarProductosAdmin(
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "stock", defaultValue = "TODOS") String stock
    ) {

        String filtro = stock.trim().toUpperCase(Locale.ROOT);

        if (!"TODOS".equals(filtro)
                && !"DISPONIBLES".equals(filtro)
                && !"AGOTADOS".equals(filtro)) {

            throw invalido("Filtro de existencias inválido.");
        }

        return listarProductosPorStock(page, filtro);
    }

    // ============================================
    // PAGINACION Y PRECIOS COMPARTIDOS
    // ============================================

    private ResponseEntity<Map<String, Object>> listarProductosPorStock(
            int page,
            String filtro
    ) {

        if (page < 0) {
            throw invalido("Página inválida.");
        }

        int size = 10;

        PageRequest paginacion = PageRequest.of(
                page,
                size,
                Sort.by("id").ascending()
        );

        Page<Producto> pageProductos = switch (filtro) {

            case "DISPONIBLES" ->
                    productoRepository.buscarDisponibles(paginacion);

            case "AGOTADOS" ->
                    productoRepository.buscarAgotados(paginacion);

            case "TODOS" ->
                    productoRepository.findAll(paginacion);

            default ->
                    throw invalido("Filtro de existencias inválido.");
        };

        TasaCambioService.TasaCambioDTO tasaActual =
                tasaCambioService.consultar();

        List<Map<String, Object>> productos = new ArrayList<>();

        for (Producto producto : pageProductos.getContent()) {

            Map<String, Object> datos = new LinkedHashMap<>();

            datos.put("id", producto.getId());
            datos.put("nombre", producto.getNombre());
            datos.put("precio", producto.getPrecio());
            datos.put("color", producto.getColor());
            datos.put("categoria", producto.getCategoria());
            datos.put("descripcion", producto.getDescripcion());
            datos.put("tallas", new ArrayList<>(producto.getTallas()));
            datos.put("foto", producto.getFoto());
            datos.put("foto2", producto.getFoto2());

            BigDecimal precioCup = null;

            if (tasaActual.configurada()
                    && producto.getPrecio() != null
                    && producto.getPrecio().signum() >= 0) {

                precioCup = tasaCambioService.convertirUsdACup(
                        producto.getPrecio(),
                        tasaActual.cupPorUsd()
                );
            }

            datos.put("precioCup", precioCup);

            productos.add(datos);
        }

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("content", productos);

        // Informacion de la tasa de cambio.

        response.put(
                "tasaCambioConfigurada",
                tasaActual.configurada()
        );

        response.put(
                "tasaCambioUsdCup",
                tasaActual.cupPorUsd()
        );

        response.put(
                "tasaCambioActualizada",
                tasaActual.fechaActualizacion()
        );

        // Informacion de paginacion.

        response.put("pageNumber", pageProductos.getNumber());
        response.put("pageSize", pageProductos.getSize());
        response.put("totalElements", pageProductos.getTotalElements());
        response.put("totalPages", pageProductos.getTotalPages());
        response.put("last", pageProductos.isLast());
        response.put("first", pageProductos.isFirst());
        response.put("empty", pageProductos.isEmpty());

        response.put(
                "nextPage",
                pageProductos.isLast() ? null : page + 1
        );

        response.put(
                "previousPage",
                pageProductos.isFirst() ? null : page - 1
        );

        response.put(
                "currentPageItems",
                pageProductos.getNumberOfElements()
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }

    // ============================================
    // 2. CREAR PRODUCTO
    // ============================================

    @PostMapping("/admin/productos")
    @Transactional
    public ResponseEntity<Producto> crearProducto(
            @RequestBody Map<String, Object> payload
    ) {

        Producto producto = new Producto();

        aplicarDatosProducto(producto, payload);

        if (payload.containsKey("tallas")) {
            actualizarTallas(producto, payload.get("tallas"));
        }

        Producto productoGuardado =
                productoRepository.saveAndFlush(producto);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(productoGuardado);
    }

    // ============================================
    // 3. ACTUALIZAR PRODUCTO
    // ============================================

    @PutMapping("/admin/productos/{id}")
    @Transactional
    public ResponseEntity<Producto> actualizarProducto(
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> payload
    ) {

        Producto producto = obtenerProductoBloqueado(id);

        aplicarDatosProducto(producto, payload);

        if (payload.containsKey("tallas")) {
            actualizarTallas(producto, payload.get("tallas"));
        }

        Producto productoActualizado =
                productoRepository.saveAndFlush(producto);

        return ResponseEntity.ok(productoActualizado);
    }

    // ============================================
    // 4. ELIMINAR PRODUCTO
    // ============================================

    @DeleteMapping("/admin/productos/{id}")
    @Transactional
    public ResponseEntity<Void> eliminarProducto(
            @PathVariable("id") Long id
    ) {

        Producto producto = obtenerProductoBloqueado(id);

        productoRepository.delete(producto);

        return ResponseEntity.ok().build();
    }

    // ============================================
    // 5. SUBIR FOTOS A CLOUDINARY
    // ============================================

    @PostMapping("/admin/productos/{id}/upload")
    @Transactional(rollbackFor = Exception.class)
    public ResponseEntity<Map<String, Object>> subirFoto(
            @PathVariable("id") Long id,

            @RequestParam(name = "archivo", required = false)
            MultipartFile archivo,

            @RequestParam(name = "archivo2", required = false)
            MultipartFile archivo2

    ) throws IOException {

        if ((archivo == null || archivo.isEmpty())
                && (archivo2 == null || archivo2.isEmpty())) {

            throw invalido("Debes enviar al menos una fotografía.");
        }

        Producto producto = obtenerProductoBloqueado(id);

        Map<String, Object> respuesta = new HashMap<>();

        respuesta.put(
                "mensaje",
                "Fotografías procesadas correctamente."
        );

        // Fotografia principal.

        if (archivo != null && !archivo.isEmpty()) {

            Map<?, ?> resultado = cloudinaryService.upload(archivo);

            String urlImagen = obtenerUrlImagen(resultado);

            ProductoFoto foto = producto.getFoto();

            if (foto == null) {
                foto = new ProductoFoto();
            }

            foto.setRuta(urlImagen);
            foto.setNombreArchivo(archivo.getOriginalFilename());

            producto.setFoto(foto);

            respuesta.put("urlFoto1", urlImagen);
        }

        // Segunda fotografia.

        if (archivo2 != null && !archivo2.isEmpty()) {

            Map<?, ?> resultado = cloudinaryService.upload(archivo2);

            String urlImagen2 = obtenerUrlImagen(resultado);

            ProductoFoto foto2 = producto.getFoto2();

            if (foto2 == null) {
                foto2 = new ProductoFoto();
            }

            foto2.setRuta(urlImagen2);
            foto2.setNombreArchivo(archivo2.getOriginalFilename());

            producto.setFoto2(foto2);

            respuesta.put("urlFoto2", urlImagen2);
        }

        Producto productoGuardado =
                productoRepository.saveAndFlush(producto);

        respuesta.put("producto", productoGuardado);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(respuesta);
    }

    // ============================================
    // 6. CONSULTAR PRODUCTO MEDIANTE QR
    // NO MODIFICA EL INVENTARIO
    // ============================================

    @GetMapping("/admin/productos/{id}/qr")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> consultarProductoQr(
            @PathVariable("id") Long id,
            @RequestParam("talla") String talla
    ) {

        if (id == null || id <= 0) {
            throw invalido("Identificador de producto inválido.");
        }

        if (talla == null
                || talla.isBlank()
                || talla.trim().length() > 20) {

            throw invalido("Talla inválida.");
        }

        // Se busca directamente el producto para permitir
        // consultar tambien productos agotados.

        Producto producto = productoRepository.findById(id)

                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Producto no encontrado."
                ));

        List<ProductoTalla> coincidencias = producto.getTallas()

                .stream()

                .filter(t -> t.getTalla() != null

                        && t.getTalla().trim().toLowerCase(Locale.ROOT)

                        .equals(talla.trim().toLowerCase(Locale.ROOT))
                )

                .toList();

        if (coincidencias.isEmpty()) {

            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Talla no encontrada."
            );
        }

        if (coincidencias.size() != 1) {

            throw conflicto("La talla está duplicada en el producto.");
        }

        ProductoTalla tallaProducto = coincidencias.get(0);

        if (tallaProducto.getStock() == null
                || tallaProducto.getStock() < 0) {

            throw conflicto(
                    "Las existencias actuales del producto son inválidas."
            );
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();

        respuesta.put("productoId", producto.getId());
        respuesta.put("nombre", producto.getNombre());
        respuesta.put("talla", tallaProducto.getTalla());
        respuesta.put("color", producto.getColor());
        respuesta.put("precio", producto.getPrecio());
        respuesta.put("stock", tallaProducto.getStock());

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(respuesta);
    }

    // ============================================
    // 7. REGISTRAR VENTA O ENTRADA MEDIANTE QR
    // EXCLUSIVO DEL ADMINISTRADOR
    // ============================================

    @PostMapping("/admin/productos/movimiento-qr")
    public ResponseEntity<MovimientoInventarioQrService.ResultadoMovimiento>
            registrarMovimientoQr(

                    @RequestParam("productoId")
                    Long productoId,

                    @RequestParam("talla")
                    String talla,

                    @RequestParam("cantidad")
                    Integer cantidad,

                    @RequestParam("tipo")
                    MovimientoInventarioQr.Tipo tipo,

                    @RequestParam("idSolicitud")
                    UUID idSolicitud

            ) {

        return ResponseEntity.ok(

                movimientoQrService.registrar(
                        productoId,
                        talla,
                        cantidad,
                        tipo,
                        idSolicitud
                )
        );
    }

    // ============================================
    // 8. COMPATIBILIDAD CON EL ESCANER ANTERIOR
    // TAMBIEN REGISTRA LAS VENTAS FISICAS
    // ============================================

    @PostMapping("/admin/productos/descontar-stock")
    public ResponseEntity<MovimientoInventarioQrService.ResultadoMovimiento>
            descontarStock(

                    @RequestParam("productoId")
                    Long productoId,

                    @RequestParam("talla")
                    String talla,

                    @RequestParam(name = "cantidad", defaultValue = "1")
                    Integer cantidad,

                    @RequestParam(name = "idSolicitud", required = false)
                    UUID idSolicitud

            ) {

        UUID solicitud = idSolicitud == null
                ? UUID.randomUUID()
                : idSolicitud;

        return ResponseEntity.ok(

                movimientoQrService.registrar(
                        productoId,
                        talla,
                        cantidad,
                        MovimientoInventarioQr.Tipo.VENTA,
                        solicitud
                )
        );
    }

    // ============================================
    // 9. DESACTIVAR ANTIGUO SISTEMA DE PEDIDOS
    // ============================================

    @PostMapping("/productos/notificar-compra")
    public ResponseEntity<Map<String, String>> notificacionAnterior() {

        return ResponseEntity

                .status(HttpStatus.GONE)

                .body(Map.of(
                        "mensaje",
                        "Este método de pedidos ya no está "
                                + "disponible. Utilice /api/pedidos."
                ));
    }

    // ============================================
    // 10. VERIFICAR AUTENTICACION DEL ADMIN
    // ============================================

    @GetMapping("/admin/auth-check")
    public ResponseEntity<Map<String, Object>> verificarAdministrador() {

        return ResponseEntity.ok(Map.of(
                "autenticado", true,
                "rol", "ADMIN"
        ));
    }

    // ============================================
    // 11. VERIFICAR ESTADO DEL BACKEND
    // UPTIMEROBOT
    // ============================================

    @GetMapping("/public/ping")
    public ResponseEntity<String> ping() {

        return ResponseEntity.ok("Pong - Server is up");
    }

    // ============================================
    // 12. OBTENER PRODUCTO BLOQUEADO
    // ============================================

    private Producto obtenerProductoBloqueado(Long id) {

        if (id == null || id <= 0) {

            throw invalido("Identificador de producto inválido.");
        }

        return productoRepository.buscarParaActualizar(id)

                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Producto no encontrado."
                ));
    }

    // ============================================
    // 13. APLICAR DATOS DEL PRODUCTO
    // ============================================

    private void aplicarDatosProducto(
            Producto producto,
            Map<String, Object> payload
    ) {

        if (payload == null) {

            throw invalido("Datos del producto no disponibles.");
        }

        producto.setNombre(
                textoRequerido(payload.get("nombre"), "nombre", 100)
        );

        // El precio original se almacena en USD.

        producto.setPrecio(
                obtenerPrecio(payload.get("precio"))
        );

        producto.setColor(
                textoOpcional(payload.get("color"), "color", 100)
        );

        producto.setCategoria(
                textoOpcional(payload.get("categoria"), "categoría", 255)
        );

        if (payload.containsKey("descripcion")) {

            producto.setDescripcion(
                    textoOpcional(
                            payload.get("descripcion"),
                            "descripción",
                            1000
                    )
            );
        }
    }

    // ============================================
    // 14. ACTUALIZAR TALLAS Y EXISTENCIAS
    // ============================================

    private record TallaSolicitada(
            String nombre,
            int stock
    ) {}

    private void actualizarTallas(
            Producto producto,
            Object valorTallas
    ) {

        if (!(valorTallas instanceof List<?> lista)) {

            throw invalido("La lista de tallas no es válida.");
        }

        Map<String, TallaSolicitada> solicitadas =
                new LinkedHashMap<>();

        for (Object elemento : lista) {

            if (!(elemento instanceof Map<?, ?> datos)) {

                throw invalido("Talla inválida.");
            }

            String nombre = textoRequerido(
                    datos.get("talla"),
                    "talla",
                    20
            );

            int stock;

            try {

                stock = new BigDecimal(
                        String.valueOf(datos.get("stock"))
                ).intValueExact();

            } catch (NumberFormatException | ArithmeticException e) {

                throw invalido("La cantidad de existencias no es válida.");
            }

            if (stock < 0) {

                throw invalido("Las existencias no pueden ser negativas.");
            }

            String clave = normalizarTalla(nombre);

            if (solicitadas.containsKey(clave)) {

                throw invalido(
                        "La talla " + nombre + " está duplicada."
                );
            }

            solicitadas.put(
                    clave,
                    new TallaSolicitada(nombre, stock)
            );
        }

        List<ProductoTalla> existentes =
                new ArrayList<>(producto.getTallas());

        Set<String> clavesExistentes = new HashSet<>();

        // Verificar tallas existentes duplicadas.

        for (ProductoTalla existente : existentes) {

            String clave = normalizarTalla(existente.getTalla());

            if (!clavesExistentes.add(clave)) {

                throw conflicto(
                        "El producto contiene tallas duplicadas."
                );
            }
        }

        // Conservar los registros existentes.

        for (ProductoTalla existente : existentes) {

            String clave = normalizarTalla(existente.getTalla());

            TallaSolicitada solicitada = solicitadas.remove(clave);

            if (solicitada == null) {

                producto.removeTalla(existente);

            } else {

                existente.setTalla(solicitada.nombre());
                existente.setStock(solicitada.stock());
            }
        }

        // Agregar solamente tallas nuevas.

        for (TallaSolicitada nueva : solicitadas.values()) {

            producto.addTalla(
                    nueva.nombre(),
                    nueva.stock()
            );
        }
    }

    // ============================================
    // 15. VALIDAR PRECIO EN USD
    // ============================================

    private BigDecimal obtenerPrecio(Object valor) {

        if (valor == null) {

            throw invalido("Debes indicar el precio.");
        }

        BigDecimal precio;

        try {

            precio = new BigDecimal(valor.toString())

                    .setScale(2, RoundingMode.UNNECESSARY);

        } catch (NumberFormatException | ArithmeticException e) {

            throw invalido("El precio indicado no es válido.");
        }

        if (precio.signum() < 0 || precio.precision() > 10) {

            throw invalido("El precio está fuera del rango permitido.");
        }

        return precio;
    }

    // ============================================
    // 16. VALIDAR URL DE CLOUDINARY
    // ============================================

    private String obtenerUrlImagen(Map<?, ?> resultado) {

        Object url = resultado.get("secure_url");

        if (!(url instanceof String ruta)
                || ruta.isBlank()
                || !ruta.startsWith("https://")
                || ruta.length() > 500) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Cloudinary no devolvió una URL válida."
            );
        }

        return ruta;
    }

    // ============================================
    // 17. VALIDACIONES DE TEXTO
    // ============================================

    private static String normalizarTalla(String talla) {

        return talla.strip()

                .replaceAll("\\s+", " ")

                .toLowerCase(Locale.ROOT);
    }

    private static String textoRequerido(
            Object valor,
            String campo,
            int maximo
    ) {

        String texto = textoOpcional(valor, campo, maximo);

        if (texto == null) {

            throw invalido("Debes indicar " + campo + ".");
        }

        return texto;
    }

    private static String textoOpcional(
            Object valor,
            String campo,
            int maximo
    ) {

        if (valor == null) {
            return null;
        }

        if (!(valor instanceof String texto)) {

            throw invalido("Valor inválido para " + campo + ".");
        }

        texto = texto.strip();

        if (texto.isEmpty()) {
            return null;
        }

        if (texto.length() > maximo
                || texto.indexOf(0) >= 0) {

            throw invalido("Valor inválido para " + campo + ".");
        }

        return texto;
    }

    // ============================================
    // 18. GESTIONAR ERRORES
    // ============================================

    private static ResponseStatusException invalido(String mensaje) {

        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                mensaje
        );
    }

    private static ResponseStatusException conflicto(String mensaje) {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                mensaje
        );
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> gestionarError(
            ResponseStatusException exception
    ) {

        String mensaje = exception.getReason() == null

                ? "No se pudo completar la operación."

                : exception.getReason();

        return ResponseEntity

                .status(exception.getStatusCode())

                .body(Map.of("mensaje", mensaje));
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> gestionarErrorImagen(
            IOException exception
    ) {

        return ResponseEntity

                .status(HttpStatus.INTERNAL_SERVER_ERROR)

                .body(Map.of(
                        "mensaje",
                        "No se pudo subir la fotografía."
                ));
    }
}