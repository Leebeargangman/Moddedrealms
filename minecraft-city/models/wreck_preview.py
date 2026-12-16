"""Preview the wreck models at their catalog scale with the driver's door knocked off."""
from PIL import Image, ImageDraw
from fleet_preview import VEHICLES, MODELS, assemble, font, scene


def picture(key, colour, width, height):
    if key == "device":
        sc = scene()
        sc.add(MODELS["hacking_device"], (0, 0, 0))
        eye, focus = (2, 2, 4.6), (0, .58, 0)
    else:
        v = VEHICLES[key]
        sc = assemble(v, colour, wreck=True)
        for x in range(-9, 10):
            for z in range(-10, 11):
                sc.cube(x, -.1, z, "metal_steel" if (x+z)%2 else "car_paint_silver", sy=.1)
        length, _, h = v["size"]
        d = max(2.65*length, 5*h, 7)
        focus = (.4 if v["doors"] else 0, h*.4, 0)
        eye = (.69*d, h*.4+.46*d, .76*d)
    return sc.render(eye, focus, (width*2, height*2), fov=15,
                     sky=(36, 57, 75)).resize((width, height), Image.Resampling.LANCZOS)


if __name__ == "__main__":
    sheet = Image.new("RGB", (1280, 1150), "#112338")
    draw = ImageDraw.Draw(sheet)
    draw.text((24, 18), "REALM CITY    /    WRECKS", font=font(30), fill="white")
    draw.text((1256, 28), "1.17     /     Driver’s door detached", font=font(17), fill="#97dcd4", anchor="ra")
    sheet.paste(picture("saloon", "red", 816, 440), (24, 80))
    sheet.paste(picture("device", None, 400, 440), (856, 80))
    draw.text((24, 532), "Saloon", font=font(21), fill="white")
    draw.text((856, 532), "Hacking device", font=font(21), fill="#97dcd4")
    for i, key in enumerate(("sports", "police_suv", "bus", "bike", "scooter", "tow")):
        x, y = 24+416*(i%3), 590+280*(i//3)
        v = VEHICLES[key]
        sheet.paste(picture(key, v["colours"][-1], 400, 224), (x, y))
        draw.text((x, y+233), v["name"], font=font(18), fill="white")
    sheet.quantize(256, dither=Image.Dither.NONE).save("previews/wrecks.png")
