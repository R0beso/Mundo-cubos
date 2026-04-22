module com.pruebas.mundocubos {
    requires javafx.controls;
    requires javafx.fxml;


    opens com.pruebas.mundocubos to javafx.fxml;
    exports com.pruebas.mundocubos;
}