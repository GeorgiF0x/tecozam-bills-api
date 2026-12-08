package com.tecozam.bills.factura.infrastructure.parser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tecozam.bills.factura.domain.Factura;
import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.factura.domain.TarjetaResumen;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * No llama a la API real de OpenAI (sin red, sin gastar tokens): prueba
 * únicamente el mapeo JSON → entidades ({@link LlmFacturaParser#construirResultado})
 * con una respuesta de ejemplo fija, que es la parte con lógica propia — la
 * llamada HTTP en sí reutiliza el mismo patrón ya usado (y probado en
 * producción) por {@code AsistenteService}.
 */
class LlmFacturaParserTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final LlmFacturaParser parser = new LlmFacturaParser("REPSOL", "fake-key", "gpt-4.1-mini");

    @Test
    @DisplayName("mapea una respuesta JSON completa a Factura/TarjetaResumen/Operacion/FacturaConceptoResumen")
    void construirResultado_mapeaTodosLosCampos() throws Exception {
        String json = """
                {
                  "numFactura": "FA-2026-001",
                  "fecha": "2026-07-31",
                  "periodoDesde": "2026-07-01",
                  "periodoHasta": "2026-07-31",
                  "vencimiento": "2026-08-15",
                  "numCuenta": "123456",
                  "nifCliente": "ESB12345678",
                  "iban": "ES9121000418450200051332",
                  "baseImponible": 100.00,
                  "totalIva": 21.00,
                  "totalFactura": 121.00,
                  "conceptos": [
                    {
                      "conceptoOriginal": "DIESEL E+",
                      "conceptoUnificado": "DIESEL",
                      "cantidad": 50.5,
                      "baseImponible": 100.00,
                      "tipoIva": 21.00,
                      "cuotaIva": 21.00,
                      "importe": 121.00
                    }
                  ],
                  "tarjetas": [
                    {
                      "numTarjeta": "1234567890123456",
                      "alias": "1234-ABC",
                      "conductor": "Juan Perez",
                      "operaciones": [
                        {
                          "referencia": "REF001",
                          "fechaHora": "2026-07-15T10:30:00",
                          "conceptoOriginal": "DIESEL E+ NEOTECH",
                          "conceptoUnificado": "DIESEL",
                          "establecimiento": "E.S. EJEMPLO",
                          "cantidad": 50.5,
                          "precioUnitario": 1.648,
                          "importeTotal": 121.00
                        }
                      ]
                    }
                  ]
                }
                """;

        JsonNode raiz = mapper.readTree(json);
        FacturaParseResult result = parser.construirResultado(raiz);

        Factura factura = result.getFactura();
        assertThat(factura.getNumFactura()).isEqualTo("FA-2026-001");
        assertThat(factura.getFecha()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(factura.getPeriodoDesde()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(factura.getPeriodoHasta()).isEqualTo(LocalDate.of(2026, 7, 31));
        assertThat(factura.getTotalFactura()).isEqualByComparingTo(new BigDecimal("121.00"));

        assertThat(result.getConceptos()).hasSize(1);
        assertThat(result.getConceptos().get(0).getConceptoUnificado()).isEqualTo("DIESEL");
        assertThat(result.getConceptos().get(0).getFactura()).isSameAs(factura);

        assertThat(result.getTarjetaResumenes()).hasSize(1);
        TarjetaResumen tr = result.getTarjetaResumenes().get(0);
        assertThat(tr.getNumTarjeta()).isEqualTo("1234567890123456");
        assertThat(tr.getFactura()).isSameAs(factura);

        assertThat(tr.getOperaciones()).hasSize(1);
        Operacion op = tr.getOperaciones().get(0);
        assertThat(op.getFechaHora()).isEqualTo(LocalDateTime.of(2026, 7, 15, 10, 30));
        assertThat(op.getConceptoUnificado()).isEqualTo("DIESEL");
        assertThat(op.getImporteTotal()).isEqualByComparingTo(new BigDecimal("121.00"));
        assertThat(op.getTarjetaResumen()).isSameAs(tr);
        assertThat(op.getFactura()).isSameAs(factura);
    }

    @Test
    @DisplayName("campos null en el JSON se mapean a null, sin lanzar excepcion")
    void construirResultado_camposNull_seMapeanComoNull() throws Exception {
        String json = """
                {
                  "numFactura": "FA-2026-002",
                  "fecha": "2026-07-31",
                  "periodoDesde": "2026-07-01",
                  "periodoHasta": "2026-07-31",
                  "vencimiento": null,
                  "numCuenta": null,
                  "nifCliente": null,
                  "iban": null,
                  "baseImponible": 0,
                  "totalIva": 0,
                  "totalFactura": 0,
                  "conceptos": [],
                  "tarjetas": []
                }
                """;

        JsonNode raiz = mapper.readTree(json);
        FacturaParseResult result = parser.construirResultado(raiz);

        assertThat(result.getFactura().getVencimiento()).isNull();
        assertThat(result.getFactura().getNumCuenta()).isNull();
        assertThat(result.getConceptos()).isEmpty();
        assertThat(result.getTarjetaResumenes()).isEmpty();
    }

    @Test
    @DisplayName("extraerTexto sobre un PDF real sigue extrayendo su texto (sin regresion)")
    void extraerTexto_pdf_extraeTexto() throws Exception {
        ByteArrayOutputStream pdfBytes = new ByteArrayOutputStream();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            doc.save(pdfBytes);
        }

        String texto = parser.extraerTexto(new ByteArrayInputStream(pdfBytes.toByteArray()));

        assertThat(texto).isNotNull();
    }

    @Test
    @DisplayName("extraerTexto sobre un Excel (.xlsx) extrae el contenido de las celdas")
    void extraerTexto_excel_extraeCeldas() throws Exception {
        ByteArrayOutputStream excelBytes = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Row fila = workbook.createSheet("Factura").createRow(0);
            fila.createCell(0).setCellValue("FA-2026-EXCEL");
            fila.createCell(1).setCellValue(121.50);
            workbook.write(excelBytes);
        }

        String texto = parser.extraerTexto(new ByteArrayInputStream(excelBytes.toByteArray()));

        assertThat(texto).contains("FA-2026-EXCEL").contains("121.5");
    }

    /** Una operacion con el descuento LIS de Moeve (factura real BA72400000032674, tarjeta ...4814). */
    private Operacion primeraOperacionCon(LlmFacturaParser lector, String dtoTotal) throws Exception {
        String json = """
                {
                  "numFactura": "BA72400000032674", "fecha": "2026-03-31",
                  "periodoDesde": null, "periodoHasta": null, "vencimiento": null,
                  "numCuenta": null, "nifCliente": null, "iban": null,
                  "baseImponible": 0, "totalIva": 0, "totalFactura": 55.95,
                  "conceptos": [],
                  "tarjetas": [{ "numTarjeta": "708011008022424814", "alias": "Y0155954M", "conductor": null,
                    "operaciones": [{ "referencia": null, "fechaHora": "2026-03-04T19:19:43",
                      "conceptoOriginal": "DIESEL STAR", "conceptoUnificado": "DIESEL",
                      "establecimiento": "E.S. LOESSA I", "cantidad": 36.36, "precioUnitario": 1.636,
                      "importeTotal": 55.95, "dtoTotal": %s }] }]
                }
                """.formatted(dtoTotal);
        return lector.construirResultado(mapper.readTree(json)).getTarjetaResumenes().get(0).getOperaciones().get(0);
    }

    @Test
    @DisplayName("Moeve: el descuento de cada operacion se guarda en negativo y el cotejo tiene el importe del ticket")
    void construirResultado_moeve_guardaElDescuento() throws Exception {
        Operacion op = primeraOperacionCon(new LlmFacturaParser("MOEVE_CEPSA", "fake-key", "gpt-4.1-mini"), "-3.527");

        assertThat(op.getDtoTotal()).isEqualByComparingTo(new BigDecimal("-3.527"));
        assertThat(op.importeAntesDeDescuento()).isEqualByComparingTo(new BigDecimal("59.477"));
    }

    @Test
    @DisplayName("Moeve: si la IA devuelve el descuento en positivo, se guarda en negativo igualmente")
    void construirResultado_moeve_descuentoPositivoSeNormaliza() throws Exception {
        Operacion op = primeraOperacionCon(new LlmFacturaParser("MOEVE_CEPSA", "fake-key", "gpt-4.1-mini"), "3.527");

        assertThat(op.getDtoTotal()).isEqualByComparingTo(new BigDecimal("-3.527"));
    }

    @Test
    @DisplayName("un codigo de proveedor nulo no rompe el lector: se trata como no Moeve")
    void construirResultado_proveedorNulo_ignoraElDescuento() throws Exception {
        Operacion op = primeraOperacionCon(new LlmFacturaParser(null, "fake-key", "gpt-4.1-mini"), "-3.527");

        assertThat(op.getDtoTotal()).isNull();
    }

    // B10 (auditoria final): antes Repsol se guardaba siempre sin descuento en modo IA y el
    // arreglo de la v1.0.23 (ticket #554: 78,18 frente a 72,57) no se aplicaba.

    @Test
    @DisplayName("B10: Repsol guarda el descuento de cada operacion en positivo, como su lector propio, y el cotejo tiene el importe del ticket")
    void construirResultado_repsol_guardaElDescuento() throws Exception {
        Operacion op = primeraOperacionCon(parser, "5.61");

        assertThat(op.getDtoTotal()).isEqualByComparingTo(new BigDecimal("5.61"));
        assertThat(op.importeAntesDeDescuento()).isEqualByComparingTo(new BigDecimal("61.56"));
    }

    @Test
    @DisplayName("B10: si la IA devuelve el descuento de Repsol (o Solred) en negativo, se guarda en positivo")
    void construirResultado_repsol_descuentoNegativoSeNormaliza() throws Exception {
        Operacion op = primeraOperacionCon(new LlmFacturaParser("SOLRED", "fake-key", "gpt-4.1-mini"), "-5.61");

        assertThat(op.getDtoTotal()).isEqualByComparingTo(new BigDecimal("5.61"));
    }

    @Test
    @DisplayName("los proveedores que no son Moeve ni Repsol (p. ej. GALP) siguen sin guardar el descuento que lea la IA")
    void construirResultado_otroProveedor_noGuardaElDescuento() throws Exception {
        Operacion op = primeraOperacionCon(new LlmFacturaParser("GALP", "fake-key", "gpt-4.1-mini"), "5.61");

        assertThat(op.getDtoTotal()).isNull();
    }

    @Test
    @DisplayName("B11: una TIENDA o un PEAJE leidos por la IA con el importe en la columna de cantidad no entran como litros; el gasoil si")
    void construirResultado_sinLitrosReales_noGuardaCantidad() throws Exception {
        String json = """
                {
                  "numFactura": "A260737025", "fecha": "2026-07-31",
                  "periodoDesde": null, "periodoHasta": null, "vencimiento": null,
                  "numCuenta": null, "nifCliente": null, "iban": null,
                  "baseImponible": 0, "totalIva": 0, "totalFactura": 0,
                  "conceptos": [],
                  "tarjetas": [{ "numTarjeta": "7078833651673556", "alias": null, "conductor": null,
                    "operaciones": [
                      { "referencia": null, "fechaHora": "2026-07-12T12:06:00", "conceptoOriginal": "TIENDA",
                        "conceptoUnificado": "OTROS", "establecimiento": "E.S. ESPINOSA", "cantidad": 12.02,
                        "precioUnitario": null, "importeTotal": 12.02, "dtoTotal": null },
                      { "referencia": null, "fechaHora": "2026-07-12T13:00:00", "conceptoOriginal": "AUTOPISTA AP-7",
                        "conceptoUnificado": "PEAJE", "establecimiento": null, "cantidad": 4.35,
                        "precioUnitario": null, "importeTotal": 4.35, "dtoTotal": null },
                      { "referencia": null, "fechaHora": "2026-07-12T12:08:00", "conceptoOriginal": "DIESEL E+",
                        "conceptoUnificado": "DIESEL", "establecimiento": "E.S. ESPINOSA", "cantidad": 32.94,
                        "precioUnitario": 1.609, "importeTotal": 53.00, "dtoTotal": null } ] }]
                }
                """;

        var ops = parser.construirResultado(mapper.readTree(json)).getTarjetaResumenes().get(0).getOperaciones();

        assertThat(ops.get(0).getCantidad()).isNull();
        assertThat(ops.get(1).getCantidad()).isNull();
        assertThat(ops.get(2).getCantidad()).isEqualByComparingTo(new BigDecimal("32.94"));
    }

    @Test
    @DisplayName("la gasolina y el AdBlue leídos por la IA conservan los litros; un lavado o un lubricante no")
    void construirResultado_gasolinaYAdblueConservanLitros() throws Exception {
        String json = """
                {
                  "numFactura": "A260737027", "fecha": "2026-07-31",
                  "periodoDesde": null, "periodoHasta": null, "vencimiento": null,
                  "numCuenta": null, "nifCliente": null, "iban": null,
                  "baseImponible": 0, "totalIva": 0, "totalFactura": 0,
                  "conceptos": [],
                  "tarjetas": [{ "numTarjeta": "7078833651673556", "alias": null, "conductor": null,
                    "operaciones": [
                      { "referencia": null, "fechaHora": "2026-07-12T12:06:00", "conceptoOriginal": "EFITEC 95",
                        "conceptoUnificado": "GASOLINA", "establecimiento": null, "cantidad": 30.5,
                        "precioUnitario": null, "importeTotal": 50.00, "dtoTotal": null },
                      { "referencia": null, "fechaHora": "2026-07-12T12:07:00", "conceptoOriginal": "ADBLUE",
                        "conceptoUnificado": "ADBLUE", "establecimiento": null, "cantidad": 10.0,
                        "precioUnitario": null, "importeTotal": 9.00, "dtoTotal": null },
                      { "referencia": null, "fechaHora": "2026-07-12T12:08:00", "conceptoOriginal": "LAVADO",
                        "conceptoUnificado": "LAVADO", "establecimiento": null, "cantidad": 8.0,
                        "precioUnitario": null, "importeTotal": 8.00, "dtoTotal": null },
                      { "referencia": null, "fechaHora": "2026-07-12T12:09:00", "conceptoOriginal": "LUBRICANTE",
                        "conceptoUnificado": "LUBRICANTE", "establecimiento": null, "cantidad": 12.5,
                        "precioUnitario": null, "importeTotal": 12.50, "dtoTotal": null } ] }]
                }
                """;

        var ops = parser.construirResultado(mapper.readTree(json)).getTarjetaResumenes().get(0).getOperaciones();

        assertThat(ops.get(0).getCantidad()).isEqualByComparingTo(new BigDecimal("30.5"));
        assertThat(ops.get(1).getCantidad()).isEqualByComparingTo(new BigDecimal("10.0"));
        assertThat(ops.get(2).getCantidad()).isNull();
        assertThat(ops.get(3).getCantidad()).isNull();
    }

    @Test
    @DisplayName("una operacion sin conceptoUnificado no tumba la lectura: se lee y su cantidad queda sin litros")
    void construirResultado_sinConceptoUnificado_noFallaYNoGuardaCantidad() throws Exception {
        String json = """
                {
                  "numFactura": "A260737026", "fecha": "2026-07-31",
                  "periodoDesde": null, "periodoHasta": null, "vencimiento": null,
                  "numCuenta": null, "nifCliente": null, "iban": null,
                  "baseImponible": 0, "totalIva": 0, "totalFactura": 0,
                  "conceptos": [],
                  "tarjetas": [{ "numTarjeta": "7078833651673556", "alias": null, "conductor": null,
                    "operaciones": [
                      { "referencia": null, "fechaHora": "2026-07-12T12:06:00", "conceptoOriginal": "LAVADO",
                        "conceptoUnificado": null, "establecimiento": "E.S. ESPINOSA", "cantidad": 9.50,
                        "precioUnitario": null, "importeTotal": 9.50, "dtoTotal": null } ] }]
                }
                """;

        var ops = parser.construirResultado(mapper.readTree(json)).getTarjetaResumenes().get(0).getOperaciones();

        assertThat(ops).hasSize(1);
        assertThat(ops.get(0).getCantidad()).isNull();
        assertThat(ops.get(0).getImporteTotal()).isEqualByComparingTo(new BigDecimal("9.50"));
    }
}
