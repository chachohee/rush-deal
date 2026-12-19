package com.rushcrew.product.presentation.dto.request;

import com.rushcrew.product.application.command.CreateOptionCommand;
import jakarta.validation.constraints.NotBlank;

public record CreateOptionRequest(

    @NotBlank(message = "사이즈를 입력해주세요.")
    String size,

    @NotBlank(message = "색상을 입력해주세요.")
    String color
) {

    public CreateOptionCommand toCommand() {
        return new CreateOptionCommand(size, color);
    }
}
