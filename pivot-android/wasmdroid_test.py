import asyncio, os, pathlib, json, time
from playwright.async_api import async_playwright

OUT=pathlib.Path("wasmdroid-evidence"); OUT.mkdir(exist_ok=True)
log=[]
def say(msg):
    print(msg,flush=True); log.append(msg)
async def main():
  async with async_playwright() as pw:
    browser=await pw.chromium.launch(headless=True,args=[
        "--enable-webgl", "--use-gl=angle", "--use-angle=swiftshader",
        "--enable-unsafe-swiftshader","--enable-features=WebAssemblyJSPI",
        "--disable-dev-shm-usage","--no-sandbox",
    ])
    page=await browser.new_page(viewport={"width":1440,"height":900},device_scale_factor=1)
    page.on("pageerror", lambda e: say("PAGE ERROR "+str(e)[:300]))
    page.on("console",lambda m: say("CONSOLE "+m.type+" "+m.text[:200]) if m.type in ("error","warning") else None)
    try:
      response=await page.goto("https://wasmdroid.dev/",wait_until="domcontentloaded",timeout=75000)
      say("HTTP "+str(response.status if response else "none"))
      await page.wait_for_timeout(12000)
      say("TITLE "+await page.title())
      say("BODY "+(await page.locator("body").inner_text(timeout=15000))[:4500])
      await page.screenshot(path=str(OUT/"landing.png"),full_page=True,timeout=45000)
      inputs=await page.locator('input[type="file"]').count()
      say("FILE INPUTS "+str(inputs))
      human_words=("verify you are human","checking your browser","captcha","turnstile","verify you're human")
      body=(await page.locator("body").inner_text()).lower()
      if any(x in body for x in human_words):
        say("STOP: Human verification present; no automated bypass.")
        return
      start=page.get_by_role("button",name="Start",exact=False)
      say("START BUTTONS "+str(await start.count()))
      if await start.count()>0 and await start.first.is_visible():
        await start.first.click(timeout=10000)
        say("Clicked Start")
        await page.wait_for_timeout(95000)
        await page.screenshot(path=str(OUT/"after-start.png"),full_page=True,timeout=60000)
        body=(await page.locator("body").inner_text())[-5000:]
        say("AFTER START "+body)
      elif await page.get_by_text("Start",exact=True).count()>0:
        await page.get_by_text("Start",exact=True).first.click(timeout=10000)
        say("Clicked visible Start text")
        await page.wait_for_timeout(85000)
        await page.screenshot(path=str(OUT/"after-start.png"),full_page=True,timeout=60000)
      else:
        say("No Start found; cannot boot WasmDroid.")
        return
      body=(await page.locator("body").inner_text()).lower()
      if any(x in body for x in human_words):
        say("STOP: Human verification before installation.")
        return
      file_inputs=page.locator('input[type="file"]')
      say("POST BOOT FILE INPUTS "+str(await file_inputs.count()))
      if await file_inputs.count() and os.path.exists("/tmp/app-debug.apk"):
        await file_inputs.first.set_input_files("/tmp/app-debug.apk")
        say("Uploaded APK to browser file selector")
        await page.wait_for_timeout(30000)
        await page.screenshot(path=str(OUT/"after-apk.png"),full_page=True,timeout=60000)
        say("AFTER APK "+(await page.locator("body").inner_text())[-5000:])
      else:
        say("No accessible APK uploader / no APK available")
    except Exception as e:
      say("ERROR "+repr(e))
      try: await page.screenshot(path=str(OUT/"error.png"),full_page=True)
      except Exception: pass
    finally:
      (OUT/"report.txt").write_text("\n".join(log),encoding="utf-8")
      await browser.close()
asyncio.run(main())
